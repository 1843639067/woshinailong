package com.whoiswei.bushinailong.hook;

import android.graphics.Rect;
import android.view.SurfaceControl;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Pick a synchronous, layer-only API. Never fall back to capturing the entire display. */
final class SuperCaptureApi {
    private final Class<?> builder;
    private final Method capture;
    private final Method uid;
    private final Method secure, protectedContent;
    private final Object secureValue, protectedValue;
    private SuperCaptureApi(Class<?> builder, Method capture, Method uid, Method secure, Object secureValue,
                            Method protectedContent, Object protectedValue) {
        this.builder = builder; this.capture = capture; this.uid = uid;
        this.secure = secure; this.secureValue = secureValue;
        this.protectedContent = protectedContent; this.protectedValue = protectedValue;
    }
    static SuperCaptureApi find(ClassLoader loader) {
        for (String name : CaptureApi.OWNERS) {
            try {
                Class<?> owner = Reflect.findClass(name, loader);
                Class<?> args = Reflect.findClass(name + "$LayerCaptureArgs", loader);
                Class<?> builder = Reflect.findClass(name + "$LayerCaptureArgs$Builder", loader);
                builder.getDeclaredConstructor(SurfaceControl.class);
                Method secure, protectedContent;
                Object secureValue, protectedValue;
                try {
                    secure = builder.getMethod("setCaptureSecureLayers", boolean.class);
                    protectedContent = builder.getMethod("setAllowProtected", boolean.class);
                    secureValue = Boolean.TRUE; protectedValue = Boolean.FALSE;
                } catch (NoSuchMethodException policyApi) {
                    // SDK 37 replaces the booleans with named content policies.
                    // Resolve their symbols; never guess policy ordinals or request protected output.
                    Class<?> policies = Reflect.findClass("android.window.ScreenCapture$ScreenCaptureParams", loader);
                    secure = builder.getMethod("setSecureContentPolicy", int.class);
                    protectedContent = builder.getMethod("setProtectedContentPolicy", int.class);
                    secureValue = policies.getField("SECURE_CONTENT_POLICY_CAPTURE").getInt(null);
                    protectedValue = policies.getField("PROTECTED_CONTENT_POLICY_REDACT").getInt(null);
                }
                builder.getMethod("setChildrenOnly", boolean.class);
                builder.getMethod("setSourceCrop", Rect.class);
                builder.getMethod("setFrameScale", float.class);
                Method uid;
                try { uid = builder.getMethod("setUid", long.class); }
                catch (NoSuchMethodException old) { uid = builder.getMethod("setUid", int.class); }
                for (Method method : owner.getDeclaredMethods()) {
                    if (!method.getName().equals("captureLayers") || !Modifier.isStatic(method.getModifiers())
                            || method.getParameterCount() != 1 || method.getParameterTypes()[0] != args
                            || method.getReturnType().isPrimitive()) continue;
                    method.getReturnType().getMethod("getHardwareBuffer");
                    method.getReturnType().getMethod("getColorSpace");
                    method.setAccessible(true); uid.setAccessible(true);
                    secure.setAccessible(true); protectedContent.setAccessible(true);
                    HookTools.log("Super screenshot capture API=" + owner.getName() + " secure=" + secure.getName()
                            + " protected=" + protectedContent.getName());
                    return new SuperCaptureApi(builder, method, uid, secure, secureValue, protectedContent, protectedValue);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { /* Shape must be supported. */ }
        }
        return null;
    }
    Object capture(SurfaceControl layer, Rect crop, int ownerUid) throws ReflectiveOperationException {
        Object value = Reflect.newInstance(builder, layer);
        secure.invoke(value, secureValue);
        protectedContent.invoke(value, protectedValue);
        Reflect.callMethod(value, "setChildrenOnly", true);
        Reflect.callMethod(value, "setSourceCrop", new Rect(crop));
        Reflect.callMethod(value, "setFrameScale", 1f);
        Object uidValue;
        if (uid.getParameterTypes()[0] == long.class) uidValue = Long.valueOf(ownerUid);
        else uidValue = Integer.valueOf(ownerUid);
        uid.invoke(value, uidValue);
        Object args = Reflect.callMethod(value, "build");
        try (SuperCapturePermit ignored = SuperCapturePermit.enter(args)) { return capture.invoke(null, args); }
    }
}
