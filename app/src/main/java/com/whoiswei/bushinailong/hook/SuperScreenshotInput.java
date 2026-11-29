package com.whoiswei.bushinailong.hook;

import android.content.Context;
import android.view.KeyEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Follow only known, trusted system input callbacks to their owning WMS. */
final class SuperScreenshotInput {
    private SuperScreenshotInput() {}
    record Event(int key, int action, int repeat, boolean canceled, long time, int device) {}
    static int injectedFlag(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> flags = Reflect.findClass("android.view.WindowManagerPolicyConstants", loader);
        Field field = flags.getDeclaredField("FLAG_INJECTED"); field.setAccessible(true);
        int flag = field.getInt(null);
        if (flag == 0) throw new IllegalStateException("Input injection policy flag unavailable");
        return flag;
    }
    static Event snapshot(KeyEvent event, int policyFlags, int injectedFlag) {
        if (event == null || event.getDeviceId() < 0 || (policyFlags & injectedFlag) != 0) return null;
        return new Event(event.getKeyCode(), event.getAction(), event.getRepeatCount(), event.isCanceled(),
                event.getEventTime(), event.getDeviceId());
    }
    static boolean deoptimizeFocusCallers(ClassLoader loader) {
        try {
            // Actual SDK 37 relay chain: WMS -> RootWindowContainer -> DisplayContent.
            for (String name : new String[]{"com.android.server.wm.RootWindowContainer",
                    "com.android.server.wm.WindowManagerService"}) {
                Class<?> type = Reflect.findClass(name, loader);
                boolean found = false;
                for (Method method : type.getDeclaredMethods()) {
                    if (!method.getName().equals("updateFocusedWindowLocked")) continue;
                    found = true;
                    if (!HookTools.api().deoptimize(method)) throw new IllegalStateException("Focus caller deoptimization rejected: " + method);
                }
                if (!found) throw new IllegalStateException("Focus relay unavailable: " + name);
            }
            return true;
        } catch (Throwable error) { HookTools.logOnce("deoptimize real focus relays", error); return false; }
    }
    static Object windowManager(Object callback) {
        if (callback == null) return null;
        ArrayDeque<Object> pending = new ArrayDeque<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        pending.add(callback); visited.add(callback);
        for (int count = 0; !pending.isEmpty() && count < 12; count++) {
            Object candidate = pending.remove();
            if (HookTools.field(candidate, "mContext") instanceof Context
                    && HookTools.field(candidate, "mGlobalLock") != null
                    && HookTools.field(candidate, "mRoot") != null) return candidate;
            for (String name : new String[]{"mService", "mWindowManagerFuncs", "mWindowManagerCallbacks"}) {
                Object next = HookTools.field(candidate, name);
                if (next != null && visited.add(next)) pending.add(next);
            }
        }
        return null;
    }
}
