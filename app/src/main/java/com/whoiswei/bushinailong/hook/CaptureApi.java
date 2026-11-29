package com.whoiswei.bushinailong.hook;

import java.lang.reflect.Method;
import java.util.function.Function;

/** Select a capture implementation by its actual argument and entry-point shapes. */
final class CaptureApi {
    static final String[] OWNERS = {
            "android.window.ScreenCaptureInternal",
            "android.window.ScreenCapture",
            "android.view.SurfaceControl"
    };
    final Class<?> owner;
    final Class<?> args;

    private CaptureApi(Class<?> owner, Class<?> args) {
        this.owner = owner;
        this.args = args;
    }

    static CaptureApi find(Function<String, Class<?>> resolve) {
        for (String name : OWNERS) {
            Class<?> owner = resolve.apply(name);
            Class<?> args = resolve.apply(name + "$CaptureArgs");
            if (owner == null || args == null) continue;
            CaptureApi api = new CaptureApi(owner, args);
            if (api.hasEntry("captureLayers")) return api;
        }
        return null;
    }

    boolean hasEntry(String name) {
        for (Method method : owner.getDeclaredMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (method.getName().equals(name) && parameters.length > 0
                    && args.isAssignableFrom(parameters[0])) return true;
        }
        return false;
    }

    boolean hasExcludeGetter() {
        for (Method method : args.getDeclaredMethods()) {
            if (method.getName().equals("getNativeExcludeLayers")
                    && method.getParameterCount() == 0
                    && method.getReturnType() == long[].class) return true;
        }
        return false;
    }
}
