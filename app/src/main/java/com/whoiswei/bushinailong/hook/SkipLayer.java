package com.whoiswei.bushinailong.hook;

import android.view.SurfaceControl;
import android.annotation.SuppressLint;
import java.lang.reflect.Method;

final class SkipLayer {
    private static final Method SET_SKIP = find();
    private SkipLayer() {}

    // Runs only in LSPosed-injected processes with non-SDK access, never in the plain manager UI.
    @SuppressLint("BlockedPrivateApi")
    private static Method find() {
        try {
            Method method = SurfaceControl.Transaction.class.getDeclaredMethod(
                    "setSkipScreenshot", SurfaceControl.class, boolean.class);
            method.setAccessible(true);
            return method;
        } catch (Throwable error) {
            HookTools.logOnce("setSkipScreenshot unavailable", error);
            return null;
        }
    }

    static boolean supported() { return SET_SKIP != null; }

    static long id(SurfaceControl surface) {
        if (surface == null || !surface.isValid()) return -1;
        try {
            return ((Number) Reflect.callMethod(surface, "getLayerId")).longValue();
        } catch (Throwable error) {
            // Android 12 has no getLayerId; isSameSurface compares this native handle.
            try {
                long handle = Reflect.getLongField(surface, "mNativeHandle");
                return handle == 0 ? -1 : handle;
            } catch (Throwable fallbackError) {
                HookTools.logOnce("read native layer identity", fallbackError);
                return -1;
            }
        }
    }

    static boolean update(SurfaceControl surface, LayerMark mark, boolean required, boolean force) {
        if (surface == null || !surface.isValid()) {
            mark.needsApply(-1, false);
            return true;
        }
        boolean needed = mark.needsApply(id(surface), required);
        if (!needed && !(force && required)) return true;
        if (!apply(surface, required)) return false;
        mark.committed(required);
        return true;
    }

    static boolean apply(Object object, boolean skip) {
        if (SET_SKIP == null || !(object instanceof SurfaceControl surface) || !surface.isValid()) {
            return false;
        }
        try (SurfaceControl.Transaction transaction = new SurfaceControl.Transaction()) {
            SET_SKIP.invoke(transaction, surface, skip);
            transaction.apply();
            return true;
        } catch (Throwable error) {
            HookTools.logOnce("apply skip layer", error);
            return false;
        }
    }
}
