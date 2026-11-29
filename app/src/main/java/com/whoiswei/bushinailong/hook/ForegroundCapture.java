package com.whoiswei.bushinailong.hook;

import android.content.pm.ActivityInfo;
import android.graphics.Rect;
import android.view.SurfaceControl;
import android.view.WindowManager;
import java.util.function.Consumer;
import com.whoiswei.bushinailong.capture.SuperCaptureStatus;

/** Read system_server's real WMS focus; never query app Activity/View focus or process importance. */
final class ForegroundCapture implements AutoCloseable {
    final String pkg;
    final int uid, rotation;
    final Rect bounds, crop;
    final SurfaceControl root;
    private final Object activity;
    private ForegroundCapture(String pkg, int uid, int rotation, Rect bounds, SurfaceControl root, Object activity) {
        this.pkg = pkg; this.uid = uid; this.rotation = rotation; this.bounds = new Rect(bounds);
        this.crop = new Rect(0, 0, bounds.width(), bounds.height()); this.root = root; this.activity = activity;
    }
    static ForegroundCapture obtain(Object wm) {
        Object lock = HookTools.field(wm, "mGlobalLock");
        if (lock == null) return null;
        synchronized (lock) {
            Data data = current(wm);
            if (data == null) return null;
            SurfaceControl copy = (SurfaceControl) Reflect.newInstance(SurfaceControl.class, data.root, "Super screenshot source");
            return new ForegroundCapture(data.pkg, data.uid, data.rotation, data.bounds, copy, data.activity);
        }
    }
    boolean stillForeground(Object wm) {
        Object lock = HookTools.field(wm, "mGlobalLock");
        if (lock == null) return false;
        synchronized (lock) {
            Data now = current(wm);
            return now != null && now.activity == activity && now.uid == uid && pkg.equals(now.pkg)
                    && now.rotation == rotation && bounds.equals(now.bounds) && root.isValid()
                    && Boolean.TRUE.equals(Reflect.callMethod(root, "isSameSurface", now.root));
        }
    }
    private record Data(String pkg, int uid, int rotation, Rect bounds, SurfaceControl root, Object activity) {}
    static String selectedPackage(Object wm) {
        Object lock = HookTools.field(wm, "mGlobalLock");
        if (lock == null) return null;
        synchronized (lock) {
            Data data = current(wm);
            return data == null ? null : data.pkg;
        }
    }
    private static Data current(Object wm) {
        Object hierarchy = HookTools.field(wm, "mRoot");
        if (hierarchy == null) return null;
        Object display = Reflect.callMethod(hierarchy, "getTopFocusedDisplayContent");
        if (display == null || ((Number) Reflect.callMethod(display, "getDisplayId")).intValue() != 0) return null;
        Object window = HookTools.field(display, "mCurrentFocus");
        // Application-only focus/importance spoofing cannot change this WMS field.
        Object params = HookTools.field(window, "mAttrs");
        if (!(params instanceof WindowManager.LayoutParams attrs) || attrs.type < 1 || attrs.type > 1999
                || attrs.type == WindowManager.LayoutParams.TYPE_APPLICATION_STARTING
                || !Boolean.TRUE.equals(Reflect.callMethod(window, "isVisible"))) return null;
        String pkg = (String) Reflect.callMethod(window, "getOwningPackage");
        int uid = ((Number) Reflect.callMethod(window, "getOwningUid")).intValue();
        if (uid <= 0 || uid >= 100000 || pkg == null || "android".equals(pkg) || !SystemPrivacy.superCapturePackage(pkg)) return null;
        Object activity = HookTools.field(window, "mActivityRecord");
        if (activity == null) return null;
        Object information = HookTools.field(activity, "info", "mActivityInfo");
        if (!(information instanceof ActivityInfo info) || !pkg.equals(info.packageName)
                || info.applicationInfo == null || uid != info.applicationInfo.uid) return null;
        Object surface = Reflect.callMethod(activity, "getSurfaceControl");
        Object rectangle = Reflect.callMethod(activity, "getBounds");
        if (!(surface instanceof SurfaceControl root) || !root.isValid() || !(rectangle instanceof Rect bounds)
                || !SuperCaptureStatus.supportedSize(bounds.width(), bounds.height())) return null;
        boolean[] owned = {true};
        // An Activity subtree must not contain a visible foreign-package window, even with shared UID.
        Reflect.callMethod(activity, "forAllWindows", (Consumer<Object>) child -> {
            if (!Boolean.TRUE.equals(Reflect.callMethod(child, "isVisible"))) return;
            owned[0] &= pkg.equals(Reflect.callMethod(child, "getOwningPackage"))
                    && uid == ((Number) Reflect.callMethod(child, "getOwningUid")).intValue();
        }, true);
        if (!owned[0]) return null;
        int rotation = ((Number) Reflect.callMethod(display, "getRotation")).intValue();
        return new Data(pkg, uid, rotation, new Rect(bounds), root, activity);
    }
    @Override public void close() { root.release(); }
}
