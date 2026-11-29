package com.whoiswei.bushinailong.hook;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import com.whoiswei.bushinailong.config.RuntimeState;
import io.github.libxposed.api.XposedInterface;

/** Installed only by onPackageReady, never by the system-server entry point. */
final class SecureWindowIsolation {
    private static volatile boolean runtimeHealthy;
    private SecureWindowIsolation() {}

    static boolean healthy() { return runtimeHealthy; }

    static boolean install(RuleClient client, ClassLoader loader, String pkg) {
        if ("android".equals(pkg)) return false;
        boolean flags = exact(Window.class, "setFlags", chain -> {
            Window window = (Window) chain.getThisObject();
            if (!applies(client, pkg, window.getContext())
                    || !SecureFlagPolicy.acceptsLayoutOwner(pkg, window.getAttributes().packageName)) {
                return chain.proceed();
            }
            Object[] args = chain.getArgs().toArray();
            args[0] = SecureFlagPolicy.clear((Integer) args[0]);
            // Also remove a flag previously written directly into getAttributes().flags.
            args[1] = (Integer) args[1] | SecureFlagPolicy.FLAG_SECURE;
            return chain.proceed(args);
        }, int.class, int.class);
        boolean attributes = exact(Window.class, "setAttributes", chain -> {
            Window window = (Window) chain.getThisObject();
            WindowManager.LayoutParams params = (WindowManager.LayoutParams) chain.getArg(0);
            if (!applies(client, pkg, window.getContext()) || params == null
                    || !SecureFlagPolicy.acceptsLayoutOwner(pkg, params.packageName)) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            args[0] = clearedCopy(params);
            return chain.proceed(args);
        }, WindowManager.LayoutParams.class);
        // Central submission covers direct LayoutParams edits, Activity, Dialog and overlay windows.
        XposedInterface.Hooker submission = chain -> {
            if (!client.rule().disableSecure) return chain.proceed();
            View view = null;
            int layoutIndex = -1;
            Object[] args = chain.getArgs().toArray();
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof View value) view = value;
                if (args[i] instanceof WindowManager.LayoutParams) layoutIndex = i;
            }
            if (view == null || layoutIndex < 0 || !applies(client, pkg, view.getContext())) {
                return chain.proceed();
            }
            WindowManager.LayoutParams params = (WindowManager.LayoutParams) args[layoutIndex];
            if (!SecureFlagPolicy.acceptsLayoutOwner(pkg, params.packageName)) return chain.proceed();
            args[layoutIndex] = clearedCopy(params);
            return chain.proceed(args);
        };
        boolean add = HookTools.methods("android.view.WindowManagerGlobal", loader, "addView", submission);
        boolean update = HookTools.methods("android.view.WindowManagerGlobal", loader, "updateViewLayout", submission);
        boolean surface = exact(SurfaceView.class, "setSecure", chain -> {
            SurfaceView view = (SurfaceView) chain.getThisObject();
            if (!applies(client, pkg, view.getContext())) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            args[0] = false;
            return chain.proceed(args);
        }, boolean.class);
        boolean surfaceConsumer = surfaceConsumer(client, loader, pkg);
        HookTools.deoptimizeMethods("android.view.Window", loader, "addFlags");
        HookTools.deoptimizeMethods("android.view.Window", loader, "clearFlags");
        boolean healthy = flags && attributes && add && update && surface && surfaceConsumer;
        runtimeHealthy = healthy;
        HookTools.log("Per-app secure flag hooks pkg=" + pkg + " installed=" + healthy);
        return healthy;
    }

    // Injected module only: private API lookup is a required capability probe. No manager-UI use;
    // blocked/missing access is caught below and makes installation fail, rather than claiming support.
    @SuppressLint("SoonBlockedPrivateApi")
    private static boolean surfaceConsumer(RuleClient client, ClassLoader loader, String pkg) {
        try {
            Field flags = SurfaceView.class.getDeclaredField("mSurfaceFlags");
            flags.setAccessible(true);
            Field secure = Reflect.findClass("android.view.SurfaceControl", loader).getDeclaredField("SECURE");
            secure.setAccessible(true);
            if (flags.getType() != int.class || Modifier.isStatic(flags.getModifiers())
                    || secure.getType() != int.class || !Modifier.isStatic(secure.getModifiers())) {
                throw new IllegalStateException("Unexpected SurfaceView secure flag fields");
            }
            int secureBit = secure.getInt(null);
            if (Integer.bitCount(secureBit) != 1) {
                throw new IllegalStateException("Invalid SurfaceControl.SECURE bit");
            }
            XposedInterface.Hooker consume = chain -> {
                SurfaceView view = (SurfaceView) chain.getThisObject();
                if (applies(client, pkg, view.getContext())) {
                    try {
                        int previous = flags.getInt(view);
                        if ((previous & secureBit) != 0) flags.setInt(view, previous & ~secureBit);
                    } catch (Throwable error) {
                        // Keep the app running and its protection intact, but never report success.
                        runtimeHealthy = false;
                        HookTools.logOnce("clear selected SurfaceView secure bit " + pkg, error);
                        client.report(RuntimeState.APP_FAILED);
                    }
                }
                return chain.proceed();
            };
            // Large consumer covers inlined setSecure callers and ROMs with direct construction.
            boolean update = exact(SurfaceView.class, "updateSurface", consume);
            // AOSP 12+ has this boundary with varying signatures; optional on vendor variants.
            HookTools.methods(SurfaceView.class, "createBlastSurfaceControls", consume);
            // Keep the private construction hook reachable even if updateSurface had inlined it.
            HookTools.deoptimizeMethods("android.view.SurfaceView", loader, "updateSurface");
            return update;
        } catch (Throwable error) {
            HookTools.logOnce("install SurfaceView secure consumer " + pkg, error);
            return false;
        }
    }

    private static boolean applies(RuleClient client, String pkg, Context owner) {
        return owner != null && SecureFlagPolicy.applies(client.rule(), pkg, owner.getPackageName());
    }

    private static WindowManager.LayoutParams clearedCopy(WindowManager.LayoutParams original) {
        if ((original.flags & SecureFlagPolicy.FLAG_SECURE) == 0) return original;
        WindowManager.LayoutParams copy = new WindowManager.LayoutParams();
        copy.copyFrom(original);
        copy.flags = SecureFlagPolicy.clear(copy.flags);
        return copy;
    }

    private static boolean exact(Class<?> type, String name, XposedInterface.Hooker callback,
                                 Class<?>... parameters) {
        try {
            Method method = Reflect.exactMethod(type, name, parameters);
            HookTools.hook(method, callback);
            return true;
        } catch (Throwable error) {
            HookTools.logOnce("install per-app secure flag hook " + type.getName() + "#" + name, error);
            return false;
        }
    }
}
