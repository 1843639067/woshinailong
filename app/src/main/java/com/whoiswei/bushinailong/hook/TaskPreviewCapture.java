package com.whoiswei.bushinailong.hook;

import android.view.SurfaceControl;
import java.lang.reflect.Method;

final class TaskPreviewCapture {
    private TaskPreviewCapture() {}
    static boolean install(ClassLoader loader) {
        Class<?> type = Reflect.findClassIfExists("com.android.server.wm.AbsAppSnapshotController", loader);
        if (type == null) return false;
        boolean installed = false;
        for (Method method : type.getDeclaredMethods()) {
            Class<?>[] params = method.getParameterTypes();
            if (!method.getName().equals("createSnapshot") || params.length < 4
                    || !params[0].getName().equals("com.android.server.wm.WindowContainer")
                    || !method.getReturnType().getName().endsWith("$ScreenshotHardwareBuffer")) continue;
            try {
                HookTools.hook(method, chain -> {
                    SnapshotScope scope = null;
                    try {
                        Object value = Reflect.callMethod(chain.getArg(0), "getSurfaceControl");
                        if (value instanceof SurfaceControl surface) {
                            long id = SkipLayer.id(surface);
                            long pointer = Reflect.getLongField(surface, "mNativeObject");
                            if (id >= 0 || pointer != 0) scope = SnapshotScope.enter(id, pointer);
                        }
                    } catch (Throwable error) { HookTools.logOnce("identify task preview root", error); }
                    try { return chain.proceed(); }
                    finally { if (scope != null) scope.close(); }
                });
                installed = true;
            } catch (Throwable error) { HookTools.logOnce("install task preview capture", error); }
        }
        HookTools.log("Isolation: task preview capture hook=" + installed);
        return installed;
    }
    static boolean allows(Object args) {
        return PreviewArguments.allows(args, layer -> layer instanceof SurfaceControl surface ? SkipLayer.id(surface) : -1);
    }
}
