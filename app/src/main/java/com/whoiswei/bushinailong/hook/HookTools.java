package com.whoiswei.bushinailong.hook;

import android.util.Log;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import io.github.libxposed.api.XposedInterface;

final class HookTools {
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();
    private static XposedInterface framework;
    private HookTools() {}
    static void initialize(XposedInterface api) { framework = api; }
    static XposedInterface api() {
        if (framework == null) throw new IllegalStateException("Modern Xposed API not initialized");
        return framework;
    }
    static void hook(Executable method, XposedInterface.Hooker hooker) {
        api().hook(method).setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH).intercept(hooker);
    }
    static boolean methods(String name, ClassLoader loader, String method, XposedInterface.Hooker callback) {
        Class<?> type = Reflect.findClassIfExists(name, loader);
        return type != null && methods(type, method, callback);
    }
    static boolean methods(Class<?> type, String name, XposedInterface.Hooker callback) {
        boolean installed = false;
        for (Method method : type.getDeclaredMethods()) {
            if (!method.getName().equals(name)) continue;
            try { hook(method, callback); installed = true; }
            catch (Throwable error) { logOnce(type.getName() + "#" + method, error); }
        }
        return installed;
    }
    static void deoptimizeMethods(String name, ClassLoader loader, String methodName) {
        Class<?> type = Reflect.findClassIfExists(name, loader);
        if (type == null) return;
        for (Method method : type.getDeclaredMethods()) {
            if (!method.getName().equals(methodName)) continue;
            try {
                if (!api().deoptimize(method)) {
                    logOnce("deoptimize " + method, new IllegalStateException("Framework rejected deoptimization"));
                }
            } catch (Throwable error) { logOnce("deoptimize " + method, error); }
        }
    }
    static void log(String message) {
        if (framework != null) framework.log(Log.INFO, "BushiNailong", message);
        else Log.i("BushiNailong", message);
    }
    static void logOnce(String operation, Throwable error) {
        if (LOGGED.add(operation)) {
            if (framework != null) framework.log(Log.ERROR, "BushiNailong", operation, error);
            else Log.e("BushiNailong", operation, error);
        }
    }
    static Object field(Object object, String... names) {
        if (object == null) return null;
        for (String name : names) {
            try { return Reflect.getObjectField(object, name); }
            catch (RuntimeException ignored) { }
        }
        return null;
    }
}
