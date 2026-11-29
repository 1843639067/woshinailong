package com.whoiswei.bushinailong.hook;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorSpace;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.SurfaceControl;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Consumer;

/** A GPU desktop buffer underneath real windows; never changes focus or task visibility. */
final class DesktopBackdrop {
    // Accessed under WMS's global lock. Only the primary display is supported for now.
    private static final Map<Object, State> STATES = new IdentityHashMap<>();
    private static Class<?> captureOwner;
    private static Handler worker;
    private static boolean installed;

    private static final class State {
        SurfaceControl layer;
        DesktopFrameKey key;
        DesktopFrameKey lastLoggedKey;
        String launcher;
        boolean pending;
        long lastAttempt;
    }

    private record Roots(SurfaceControl home, SurfaceControl wallpaper, Object activity,
                         String launcher, DesktopFrameKey key) implements AutoCloseable {
        @Override public void close() {
            home.release();
            wallpaper.release();
        }
    }

    private DesktopBackdrop() {}

    static void install(ClassLoader loader) {
        CaptureApi api = CaptureApi.find(name -> Reflect.findClassIfExists(name, loader));
        if (api == null) return;
        captureOwner = api.owner;
        installed = HookTools.methods("com.android.server.wm.DisplayContent", loader, "prepareSurfaces", chain -> {
            Object result = chain.proceed();
            Object display = chain.getThisObject();
            try {
                SystemPrivacy.rememberService(HookTools.field(display, "mWmService"));
                update(display);
            } catch (Throwable error) {
                State state = STATES.get(display);
                try { if (state != null) discard(state); }
                catch (Throwable cleanup) { HookTools.logOnce("remove desktop backdrop", cleanup); }
                HookTools.logOnce("desktop backdrop update", error);
            }
            return result;
        });
        HookTools.methods("com.android.server.wm.DisplayContent", loader, "removeImmediately", chain -> {
            State state = STATES.remove(chain.getThisObject());
            try { if (state != null) discard(state); }
            catch (Throwable error) { HookTools.logOnce("remove display backdrop", error); }
            return chain.proceed();
        });
        HookTools.log("Isolation: desktop backdrop hook=" + installed);
    }

    private static Handler worker() {
        if (worker == null) {
            HandlerThread thread = new HandlerThread("IsolationDesktop");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        return worker;
    }

    private static Object call(Object target, String method, Object... args) {
        return Reflect.callMethod(target, method, args);
    }

    private static boolean yes(Object target, String method) {
        return target != null && Boolean.TRUE.equals(call(target, method));
    }

    private static SurfaceControl surface(Object container) {
        Object value = call(container, "getSurfaceControl");
        if (!(value instanceof SurfaceControl result) || !result.isValid()) {
            throw new IllegalStateException("Desktop source surface unavailable");
        }
        return result;
    }

    private static SurfaceControl copy(SurfaceControl source) {
        return (SurfaceControl) Reflect.newInstance(SurfaceControl.class,
                source, "Isolation desktop source");
    }

    private static DesktopFrameKey key(Object display) {
        Object info = call(display, "getDisplayInfo");
        Object wm = SystemPrivacy.service();
        return new DesktopFrameKey(Reflect.getIntField(info, "logicalWidth"),
                Reflect.getIntField(info, "logicalHeight"),
                Reflect.getIntField(info, "rotation"),
                Reflect.getIntField(wm, "mCurrentUserId"), SkipLayer.id(surface(display)));
    }

    private static boolean unlocked(Object display) {
        // Do not make a cached unlocked desktop visible on the lockscreen or ambient display.
        Object policy = HookTools.field(SystemPrivacy.service(), "mPolicy");
        return yes(policy, "isScreenOn") && !yes(display, "isKeyguardLocked");
    }

    private static Object cleanHome(Object display) {
        if (!unlocked(display)) return null;
        Object focus = HookTools.field(display, "mCurrentFocus");
        Object activity = HookTools.field(focus, "mActivityRecord");
        Object task = SystemPrivacy.task(focus);
        if (activity == null || task == null || !yes(activity, "isActivityTypeHome")
                || !yes(focus, "isDrawn") || !yes(focus, "isVisible")
                || yes(task, "inTransition") || yes(task, "isAnimatingByRecents")
                || HookTools.field(SystemPrivacy.service(), "mRecentsAnimationController") != null
                || SystemPrivacy.protectedWindow(focus)) return null;
        DesktopFrameKey current = key(display);
        if (Reflect.getIntField(activity, "mUserId") != current.user()) return null;
        // Do not sample overview, a floating app, dialogs, or a transition over the desktop.
        boolean[] clear = {true};
        call(display, "forAllWindows", (Consumer<Object>) win -> {
            if (!yes(win, "isVisible")) return;
            Object other = HookTools.field(win, "mActivityRecord");
            if (other != null && other != activity) clear[0] = false;
        }, true);
        return clear[0] ? activity : null;
    }

    private static boolean needsBackdrop(Object display) {
        if (!unlocked(display)) return false;
        // A visible opaque app must cover the buffer on the physical display.
        // Never put a saved desktop under a transparent activity or a floating window.
        boolean[] opaque = {false};
        call(display, "forAllWindows", (Consumer<Object>) win -> {
            if (opaque[0] || !SystemPrivacy.protectedWindow(win)
                    || !yes(win, "isVisible") || !yes(win, "isObscuringDisplay")) return;
            Object task = SystemPrivacy.task(win);
            if (task != null && yes(task, "inFullscreenWindowingMode")
                    && !yes(task, "inTransition")) opaque[0] = true;
        }, true);
        return opaque[0];
    }

    private static void update(Object display) {
        if (((Number) call(display, "getDisplayId")).intValue() != 0) return;
        State state = STATES.computeIfAbsent(display, ignored -> new State());
        if (!SystemPrivacy.hasPrivacyRules()) {
            discard(state);
            return;
        }
        DesktopFrameKey current = key(display);
        if (state.key != null && !state.key.accepts(current)) discard(state);
        if (SystemPrivacy.protectedPackage(state.launcher)) discard(state);
        if (!current.valid()) return;
        if (state.layer != null && state.layer.isValid()) {
            Object transaction = call(display, "getPendingTransaction");
            call(transaction, needsBackdrop(display) ? "show" : "hide", state.layer);
        }
        Object activity = cleanHome(display);
        if (activity == null) return;
        String launcher = (String) HookTools.field(activity, "packageName");
        if (state.launcher != null && !state.launcher.equals(launcher)) discard(state);
        long now = SystemClock.elapsedRealtime();
        if (!state.pending && (state.lastAttempt == 0 || now - state.lastAttempt >= 5000)) {
            state.pending = true;
            state.lastAttempt = now;
            worker().postDelayed(() -> capture(display, state), 350);
        }
    }

    private static Roots roots(Object display) {
        Object activity = cleanHome(display);
        if (activity == null) return null;
        Object controller = HookTools.field(display, "mWallpaperController");
        Object wallpaper = call(controller, "getTopVisibleWallpaper");
        Object token = HookTools.field(wallpaper, "mToken");
        if (token == null) return null;
        // Capture only these two subtrees. Even if focus changes during capture, no
        // unrelated app, notification, or overlay can become part of the saved desktop.
        SurfaceControl home = copy(surface(activity));
        try {
            return new Roots(home, copy(surface(token)), activity,
                    (String) HookTools.field(activity, "packageName"), key(display));
        } catch (Throwable error) {
            home.release();
            throw error;
        }
    }

    private static Bitmap captureRoot(SurfaceControl root, DesktopFrameKey key) {
        Object result = Reflect.callStaticMethod(captureOwner, "captureLayers", root,
                new Rect(0, 0, key.width(), key.height()), 1f);
        if (result == null) throw new IllegalStateException("Desktop source capture failed");
        HardwareBuffer buffer = (HardwareBuffer) call(result, "getHardwareBuffer");
        Object gainmap = HookTools.field(result, "mGainmap");
        Bitmap hardware = null;
        try {
            if (yes(result, "containsSecureLayers")) {
                throw new IllegalStateException("Secure content cannot be cached as desktop");
            }
            hardware = Bitmap.wrapHardwareBuffer(buffer, (ColorSpace) call(result, "getColorSpace"));
            if (hardware == null) throw new IllegalStateException("Desktop bitmap unavailable");
            Bitmap software = hardware.copy(Bitmap.Config.ARGB_8888, true);
            if (software == null) throw new IllegalStateException("Desktop bitmap copy failed");
            return software;
        } finally {
            if (hardware != null) hardware.recycle();
            if (buffer != null) buffer.close();
            if (gainmap instanceof HardwareBuffer extra && extra != buffer) extra.close();
        }
    }

    private static void capture(Object display, State state) {
        Object lock = HookTools.field(SystemPrivacy.service(), "mGlobalLock");
        if (lock == null) return;
        Roots sources = null;
        Bitmap wallpaper = null;
        Bitmap home = null;
        Bitmap merged = null;
        Bitmap hardware = null;
        HardwareBuffer buffer = null;
        try {
            synchronized (lock) {
                if (STATES.get(display) != state || !SystemPrivacy.hasPrivacyRules()) return;
                sources = roots(display);
            }
            if (sources == null || !sources.key().valid()) return;
            // No WMS lock is held while waiting for SurfaceFlinger/GPU work.
            wallpaper = captureRoot(sources.wallpaper(), sources.key());
            home = captureRoot(sources.home(), sources.key());
            if (wallpaper.getWidth() != sources.key().width() || wallpaper.getHeight() != sources.key().height()
                    || home.getWidth() != wallpaper.getWidth() || home.getHeight() != wallpaper.getHeight()) {
                throw new IllegalStateException("Desktop source geometry changed during capture");
            }
            merged = wallpaper;
            wallpaper = null;
            Canvas canvas = new Canvas(merged);
            canvas.drawBitmap(home, 0, 0, null);
            home.recycle();
            home = null;
            hardware = merged.copy(Bitmap.Config.HARDWARE, false);
            if (hardware == null) throw new IllegalStateException("Desktop GPU buffer unavailable");
            buffer = hardware.getHardwareBuffer();
            synchronized (lock) {
                if (STATES.get(display) != state || !SystemPrivacy.hasPrivacyRules()
                        || cleanHome(display) != sources.activity()
                        || !sources.key().accepts(key(display))) return;
                publish(display, state, sources, buffer);
            }
        } catch (Throwable error) {
            HookTools.logOnce("desktop cache unavailable; retaining capture exclusions", error);
        } finally {
            if (sources != null) sources.close();
            if (buffer != null) buffer.close();
            if (hardware != null) hardware.recycle();
            if (merged != null) merged.recycle();
            if (home != null) home.recycle();
            if (wallpaper != null) wallpaper.recycle();
            synchronized (lock) { state.pending = false; }
        }
    }

    private static void publish(Object display, State state, Roots sources, HardwareBuffer buffer) {
        SurfaceControl created = null;
        try {
            if (state.layer == null || !state.layer.isValid()) {
                Object builder = Reflect.newInstance(SurfaceControl.Builder.class);
                call(builder, "setName", "Isolation desktop backdrop");
                call(builder, "setParent", surface(display));
                call(builder, "setBufferSize", sources.key().width(), sources.key().height());
                call(builder, "setFormat", PixelFormat.RGBA_8888);
                created = (SurfaceControl) call(builder, "build");
            }
            SurfaceControl layer = created != null ? created : state.layer;
            try (SurfaceControl.Transaction transaction = new SurfaceControl.Transaction()) {
                call(transaction, "setLayer", layer, Integer.MIN_VALUE);
                call(transaction, "setBuffer", layer, buffer);
                call(transaction, "setColorSpace", layer, ColorSpace.get(ColorSpace.Named.SRGB));
                call(transaction, "hide", layer);
                transaction.apply();
            }
            state.layer = layer;
            created = null;
            state.key = sources.key();
            state.launcher = sources.launcher();
            if (state.lastLoggedKey == null || !state.lastLoggedKey.equals(state.key)) {
                HookTools.log("Isolation: desktop cached " + state.key.width() + "x"
                        + state.key.height() + " rotation=" + state.key.rotation());
                state.lastLoggedKey = state.key;
            }
        } finally {
            if (created != null) remove(created);
        }
    }

    private static void remove(SurfaceControl layer) {
        try {
            if (layer.isValid()) {
                try (SurfaceControl.Transaction transaction = new SurfaceControl.Transaction()) {
                    call(transaction, "remove", layer);
                    transaction.apply();
                }
            }
        } finally { layer.release(); }
    }

    private static void discard(State state) {
        SurfaceControl old = state.layer;
        state.layer = null;
        state.key = null;
        state.launcher = null;
        state.lastAttempt = 0;
        if (old != null) remove(old);
    }

    static void refresh() {
        if (!installed) return;
        Object lock = HookTools.field(SystemPrivacy.service(), "mGlobalLock");
        if (lock == null) return;
        synchronized (lock) {
            for (Map.Entry<Object, State> entry : STATES.entrySet()) {
                try {
                    if (!SystemPrivacy.hasPrivacyRules()) discard(entry.getValue());
                    else update(entry.getKey());
                } catch (Throwable error) {
                    try { discard(entry.getValue()); }
                    catch (Throwable cleanup) { HookTools.logOnce("remove desktop backdrop", cleanup); }
                    HookTools.logOnce("refresh desktop backdrop", error);
                }
            }
            // Request a placement to commit visibility in the same transaction as app windows.
            Object placer = HookTools.field(SystemPrivacy.service(), "mWindowPlacerLocked");
            try { call(placer, "requestTraversal"); }
            catch (Throwable error) { HookTools.logOnce("request desktop placement", error); }
        }
    }
}
