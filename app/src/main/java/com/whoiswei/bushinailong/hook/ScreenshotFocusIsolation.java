package com.whoiswei.bushinailong.hook;

import android.content.pm.ApplicationInfo;
import android.os.IInterface;
import android.view.WindowManager;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface;

final class ScreenshotFocusIsolation {
    private static final Map<Object, Boolean> PROTECTED = new WeakHashMap<>();
    private static volatile boolean failed;

    private ScreenshotFocusIsolation() {}

    static boolean install(ClassLoader loader) {
        Class<?> wm = Reflect.findClassIfExists("com.android.server.wm.WindowManagerService", loader);
        boolean add = wm != null && installMethods(wm, "addWindow", true);
        boolean relayout = wm != null && installMethods(wm, "relayoutWindow", false);
        HookTools.log("Screenshot focus hooks: add=" + add + " relayout=" + relayout
                + "; real View and IME focus retained");
        return add && relayout;
    }

    static boolean healthy() { return !failed; }

    private static boolean installMethods(Class<?> wm, String name, boolean adding) {
        boolean installed = false;
        boolean complete = true;
        for (Method method : wm.getDeclaredMethods()) {
            if (!name.equals(method.getName())) continue;
            Class<?>[] types = method.getParameterTypes();
            int index = paramsIndex(types);
            if (index < 2 || !"com.android.server.wm.Session".equals(types[0].getName())
                    || adding && (index + 2 >= types.length || types[index + 2] != int.class)) {
                complete = false;
                HookTools.logOnce("unsupported screenshot focus " + method,
                        new IllegalStateException("Unknown WMS window signature"));
                continue;
            }
            XposedInterface.Hooker hook = chain -> {
                Object[] arguments = chain.getArgs().toArray();
                Change change;
                try {
                    change = prepare(chain.getThisObject(), arguments, index, adding);
                } catch (Throwable error) {
                    failed = true;
                    SystemPrivacy.focusFailed(error);
                    return chain.proceed();
                }
                if (change == null) return chain.proceed();
                Object result;
                if (change.params == null) result = chain.proceed();
                else {
                    arguments[index] = change.params;
                    result = chain.proceed(arguments);
                }
                if (!(result instanceof Integer code) || code >= 0) {
                    synchronized (PROTECTED) { PROTECTED.put(change.client, true); }
                }
                return result;
            };
            try {
                HookTools.hook(method, hook);
                installed = true;
            } catch (Throwable error) {
                complete = false;
                HookTools.logOnce("install screenshot focus " + method, error);
            }
        }
        return installed && complete;
    }

    static int paramsIndex(Class<?>[] types) {
        for (int i = 0; i < types.length; i++) {
            if (types[i] == WindowManager.LayoutParams.class) return i;
        }
        return -1;
    }

    private static Change prepare(Object wm, Object[] arguments, int index, boolean adding) {
        Object uid = HookTools.field(arguments[0], "mUid");
        if (!(uid instanceof Integer caller)
                || !Boolean.TRUE.equals(HookTools.field(arguments[0], "mCanAddInternalSystemWindow"))
                || !(arguments[1] instanceof IInterface window)) return null;
        SystemPrivacy.rememberService(wm);
        Object key = window.asBinder();
        Object lock = HookTools.field(wm, "mGlobalLock");
        if (lock == null) throw new IllegalStateException("Screenshot focus WMS lock unavailable");
        synchronized (lock) {
            Object existing = adding ? null : Reflect.callMethod(
                    wm, "windowForClientLocked", arguments[0], arguments[1], false);
            Object supplied = arguments[index] == null
                    ? HookTools.field(existing, "mAttrs") : arguments[index];
            if (!(supplied instanceof WindowManager.LayoutParams params)) return null;
            if (!ScreenshotFocusPolicy.transientOverlay(true, params.packageName, params.type, params.getTitle())) {
                synchronized (PROTECTED) { PROTECTED.remove(key); }
                return null;
            }
            Object process = HookTools.field(arguments[0], "mProcess");
            if (process == null) {
                Object processes = HookTools.field(HookTools.field(wm, "mAtmService"), "mProcessMap");
                Object pid = HookTools.field(arguments[0], "mPid");
                if (processes != null && pid instanceof Integer) {
                    process = Reflect.callMethod(processes, "getProcess", pid);
                }
            }
            // The WMS process map shares this lock; no PackageManager call under mGlobalLock.
            Object owner = HookTools.field(process, "mInfo");
            if (!(owner instanceof ApplicationInfo info)) {
                throw new IllegalStateException("Screenshot window owner information unavailable");
            }
            if (!ScreenshotFocusPolicy.trustedOwner(caller, info.uid, info.flags, true,
                    info.packageName, params.packageName)) return null;
            boolean retained;
            synchronized (PROTECTED) {
                // A later relayout must not acquire focus after the app changed underneath
                // a screenshot overlay that already opted out during this window's lifetime.
                retained = !adding && PROTECTED.containsKey(key);
                if (adding) PROTECTED.remove(key);
            }
            Object display = adding
                    ? Reflect.callMethod(HookTools.field(wm, "mRoot"), "getDisplayContent", arguments[index + 2])
                    : existing == null ? null : Reflect.callMethod(existing, "getDisplayContent");
            Object focus = HookTools.field(display, "mCurrentFocus");
            boolean protect = retained || SystemPrivacy.focusProtectedWindow(focus);
            if (!protect) return null;
            int flags = ScreenshotFocusPolicy.flags(params.flags, protect);
            // Remember an already non-focusable overlay too, in case it clears the flag later.
            if (flags == params.flags) return new Change(key, null);
            WindowManager.LayoutParams copy = ScreenshotFocusPolicy.nonFocusableCopy(params);
            return new Change(key, copy);
        }
    }

    private record Change(Object client, WindowManager.LayoutParams params) {}
}
