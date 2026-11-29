package com.whoiswei.bushinailong.hook;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.SurfaceControl;
import android.view.WindowManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import com.whoiswei.bushinailong.config.RuntimeState;

final class SystemPrivacy {
    private static final Map<SurfaceControl, LayerMark> MARKS = new WeakHashMap<>();
    // Both the system Context and WMS have the lifetime of system_server.
    @SuppressLint("StaticFieldLeak")
    private static volatile RuleClient client;
    private static volatile Object service;
    private static boolean hooked;
    private static boolean captureHooked;
    private static boolean previewHooked;

    private SystemPrivacy() {}

    static void install(ClassLoader loader) {
        try { SuperScreenshot.install(loader); }
        catch (Throwable error) { HookTools.logOnce("optional super screenshot installation", error); }
        hooked = HookTools.methods("com.android.server.wm.WindowStateAnimator", loader, "createSurfaceLocked", chain -> {
            Object result = chain.proceed();
            onWindow(chain.getThisObject(), true);
            return result;
        });
        hooked |= HookTools.methods("com.android.server.wm.WindowStateAnimator", loader, "prepareSurfaceLocked", chain -> {
            onWindow(chain.getThisObject(), false);
            return chain.proceed();
        });
        previewHooked = TaskPreviewCapture.install(loader);
        captureHooked = CaptureExclusions.install(loader);
        CaptureDecorations.install(loader);
        DesktopBackdrop.install(loader);
        HookTools.methods("com.android.server.wm.WindowManagerService", loader, "captureDisplay", chain -> {
            try { rememberService(chain.getThisObject()); }
            catch (Throwable error) { HookTools.logOnce("remember capture service", error); }
            return chain.proceed();
        });
        try {
            Class<?> type = Reflect.findClass("android.app.ActivityThread", loader);
            Object thread = Reflect.callStaticMethod(type, "currentActivityThread");
            if (thread != null) bootstrap((Context) Reflect.callMethod(thread, "getSystemContext"));
        } catch (Throwable error) { HookTools.logOnce("deferred system bootstrap", error); }
    }

    private static void onWindow(Object animator, boolean force) {
        try {
            rememberService(HookTools.field(animator, "mService"));
            Object win = HookTools.field(animator, "mWin");
            if (win != null && !updateWindow(win, force)) failed("mark window", null);
        } catch (Throwable error) { failed("system window surface", error); }
    }

    static void rememberService(Object wm) {
        if (wm == null) return;
        service = wm;
        Object context = HookTools.field(wm, "mContext");
        if (context instanceof Context ctx) bootstrap(ctx);
    }

    static Object service() { return service; }

    static boolean superCapturePackage(String pkg) {
        RuleClient source = client;
        return pkg != null && source != null && source.rule(pkg).superCapture;
    }

    static boolean hasPrivacyRules() { return client != null && client.hasPrivacyRules(); }

    static boolean protectedPackage(String pkg) {
        return pkg != null && client != null && client.rule(pkg).privacy;
    }

    static boolean protectedWindow(Object win) {
        String pkg = owner(win);
        return pkg != null && client != null && client.rule(pkg).privacy;
    }

    static boolean focusProtectedWindow(Object win) {
        String pkg = owner(win);
        return pkg != null && client != null && ScreenshotFocusPolicy.protects(client.rule(pkg));
    }

    static void focusFailed(Throwable error) {
        HookTools.logOnce("screenshot focus isolation", error);
        RuleClient source = client;
        if (source != null) source.report(RuntimeState.FOCUS_UNAVAILABLE);
    }

    static boolean protectedContainer(Object container) {
        if (container == null) return false;
        if (protectedWindow(container)) return true;
        boolean[] result = {false};
        try {
            Reflect.callMethod(container, "forAllWindows", (Consumer<Object>) win ->
                    result[0] |= protectedWindow(win), true);
        } catch (Throwable ignored) { /* Unknown owners are never expanded to a shared ancestor. */ }
        return result[0];
    }

    private static synchronized void bootstrap(Context context) {
        if (client != null || context == null) return;
        client = new RuleClient(context, "android", true);
        client.start(SystemPrivacy::refresh);
        client.report(status(true));
    }

    private static int status(boolean applied) {
        int status = RuntimeState.system(hooked, SkipLayer.supported(), captureHooked, applied);
        return status == RuntimeState.SYSTEM_READY && !previewHooked
                ? RuntimeState.PREVIEW_UNAVAILABLE : status;
    }

    private static void forWindows(Consumer<Object> consumer) {
        Object wm = service;
        if (wm == null) throw new IllegalStateException("WindowManagerService not observed yet");
        Object lock = HookTools.field(wm, "mGlobalLock");
        Object root = HookTools.field(wm, "mRoot");
        if (lock == null || root == null) throw new IllegalStateException("WMS window tree unavailable");
        synchronized (lock) {
            Reflect.callMethod(root, "forAllWindows", consumer, true);
        }
    }

    private static void refresh() {
        try { SuperScreenshot.refreshStatus(); }
        catch (Throwable error) { HookTools.logOnce("optional super screenshot status", error); }
        if (service == null) return; // Normal during early boot; creation hooks handle first windows.
        try {
            boolean[] success = {true};
            forWindows(win -> success[0] &= updateWindow(win, false));
            CaptureDecorations.refresh();
            DesktopBackdrop.refresh();
            client.report(status(success[0]));
        } catch (Throwable error) { failed("refresh system windows", error); }
    }

    private static boolean updateWindow(Object win, boolean force) {
        String pkg = owner(win);
        if (pkg == null) return true;
        RuleClient source = client;
        Object task = previewHooked ? task(win) : null;
        Object container = HookTools.field(task, "mSurfaceControl");
        if (container instanceof SurfaceControl surface && surface.isValid()) {
            // The task is omitted by children-only task snapshots. Its inherited skip flag
            // still protects the complete task on external captures and mirrored displays.
            boolean[] required = {false};
            try {
                Reflect.callMethod(task, "forAllWindows", (Consumer<Object>) child -> {
                    String childOwner = owner(child);
                    required[0] |= childOwner != null && source != null && source.rule(childOwner).privacy;
                }, true);
                if (!update(surface, required[0], force)) return false;
                // Clear only descendant flags previously applied by this module's fallback.
                // Establish the parent protection first, never expose a capture interval.
                boolean success = true;
                for (SurfaceControl child : surfaces(win)) {
                    synchronized (MARKS) {
                        LayerMark mark = MARKS.get(child);
                        if (mark != null) success &= SkipLayer.update(child, mark, false, false);
                    }
                }
                return success;
            } catch (Throwable error) {
                HookTools.logOnce("enumerate protected task windows", error);
            }
        }
        boolean required = source != null && source.rule(pkg).privacy;
        boolean success = true;
        for (SurfaceControl surface : surfaces(win)) success &= update(surface, required, force);
        return success;
    }

    private static boolean update(SurfaceControl surface, boolean required, boolean force) {
        synchronized (MARKS) {
            LayerMark mark = MARKS.computeIfAbsent(surface, ignored -> new LayerMark());
            return SkipLayer.update(surface, mark, required, force);
        }
    }

    static Object task(Object win) {
        try { return Reflect.callMethod(win, "getTask"); }
        catch (Throwable error) { return null; }
    }

    static String owner(Object win) {
        Object activity = HookTools.field(win, "mActivityRecord");
        Object pkg = HookTools.field(activity, "packageName");
        if (!(pkg instanceof String)) {
            Object attrs = HookTools.field(win, "mAttrs");
            if (attrs instanceof WindowManager.LayoutParams params) pkg = params.packageName;
        }
        if (!(pkg instanceof String name) || "android".equals(name)
                || "com.whoiswei.bushinailong".equals(name)) return null;
        return name;
    }

    private static List<SurfaceControl> surfaces(Object win) {
        List<SurfaceControl> result = new ArrayList<>(3);
        add(result, HookTools.field(win, "mSurfaceControl"));
        Object animator = HookTools.field(win, "mWinAnimator");
        add(result, HookTools.field(HookTools.field(animator, "mSurfaceController"), "mSurfaceControl"));
        // Include the activity container for starting windows and child/animation surfaces.
        add(result, HookTools.field(HookTools.field(win, "mActivityRecord"), "mSurfaceControl"));
        return result;
    }

    private static List<SurfaceControl> captureSurfaces(Object win) {
        List<SurfaceControl> result = surfaces(win);
        // Explicit exclusions also cover external children-only captures of a task.
        add(result, HookTools.field(task(win), "mSurfaceControl"));
        CaptureDecorations.collect(win, result);
        return result;
    }

    static void add(List<SurfaceControl> result, Object value) {
        if (value instanceof SurfaceControl surface && surface.isValid()) result.add(surface);
    }

    /** Owned copies: callers must release these, never WMS's original SurfaceControls. */
    static List<SurfaceControl> captureLayers() {
        RuleClient current = client;
        if (current == null || !current.hasPrivacyRules()) return new ArrayList<>();
        Map<Long, SurfaceControl> copies = new LinkedHashMap<>();
        try {
            forWindows(win -> {
                String pkg = owner(win);
                RuleClient source = client;
                if (pkg == null || source == null || !source.rule(pkg).privacy) return;
                for (SurfaceControl surface : captureSurfaces(win)) {
                    copyLayer(copies, surface);
                }
            });
            CaptureDecorations.copyProtected(copies);
            return new ArrayList<>(copies.values());
        } catch (Throwable error) {
            for (SurfaceControl copy : copies.values()) copy.release();
            throw error;
        }
    }

    static void copyLayer(Map<Long, SurfaceControl> copies, SurfaceControl surface) {
        if (!surface.isValid()) return;
        long id = SkipLayer.id(surface);
        long key = id >= 0 ? id : Long.MIN_VALUE + copies.size();
        if (!copies.containsKey(key)) {
            SurfaceControl copy = (SurfaceControl) Reflect.newInstance(
                    SurfaceControl.class, surface, "Isolation capture exclusion");
            copies.put(key, copy);
        }
    }

    static void failed(String operation, Throwable error) {
        if (error != null) HookTools.logOnce(operation, error);
        RuleClient source = client;
        if (source != null) source.report(status(false));
    }
}
