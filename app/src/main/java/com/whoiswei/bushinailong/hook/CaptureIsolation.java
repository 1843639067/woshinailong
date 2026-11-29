package com.whoiswei.bushinailong.hook;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.ImageReader;
import android.os.Handler;
import android.view.PixelCopy;
import android.view.Surface;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

final class CaptureIsolation {
    private static final Map<VirtualDisplay, BlankFrames> DISPLAYS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, List<VirtualDisplay>> PROJECTIONS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private CaptureIsolation() {}

    static void install(RuleClient client, ClassLoader loader) {
        HookTools.methods("android.media.projection.MediaProjection", loader, "createVirtualDisplay", chain -> {
            if (!client.rule().security) return chain.proceed();
            try {
                VirtualDisplay result = createBlank(client.context(), chain.getArgs().toArray(), client);
                if (result != null) synchronized (PROJECTIONS) {
                    PROJECTIONS.computeIfAbsent(chain.getThisObject(), key -> new ArrayList<>()).add(result);
                }
                return result;
            } catch (Throwable error) {
                HookTools.logOnce("isolate media projection", error);
                return null; // Never resume the real mirror on a replacement failure.
            }
        });
        HookTools.methods("android.hardware.display.VirtualDisplay", loader, "setSurface", chain -> {
            BlankFrames producer = DISPLAYS.get(chain.getThisObject());
            if (producer == null) return chain.proceed();
            producer.setSurface((Surface) chain.getArg(0));
            return null;
        });
        HookTools.methods("android.hardware.display.VirtualDisplay", loader, "getSurface", chain -> {
            BlankFrames producer = DISPLAYS.get(chain.getThisObject());
            return producer != null ? producer.getSurface() : chain.proceed();
        });
        HookTools.methods("android.hardware.display.VirtualDisplay", loader, "release", chain -> {
            BlankFrames producer = DISPLAYS.remove(chain.getThisObject());
            if (producer != null) producer.close();
            synchronized (PROJECTIONS) {
                for (List<VirtualDisplay> values : PROJECTIONS.values()) values.remove(chain.getThisObject());
            }
            return chain.proceed();
        });
        HookTools.methods("android.media.projection.MediaProjection", loader, "stop", chain -> {
            List<VirtualDisplay> values = PROJECTIONS.remove(chain.getThisObject());
            if (values != null) for (VirtualDisplay display : new ArrayList<>(values)) display.release();
            return chain.proceed();
        });
        hookPixelCopy(client, loader);
        hookHardwareScreenshots(client, loader);
    }

    private static VirtualDisplay createBlank(Context context, Object[] args, RuleClient client) {
        if (context == null) throw new IllegalStateException("Isolated projection requested before Application.attach");
        String name;
        int width;
        int height;
        int density;
        Surface target;
        VirtualDisplay.Callback callback;
        Handler handler;
        if (args.length >= 8 && args[0] instanceof String) {
            name = (String) args[0];
            width = (Integer) args[1];
            height = (Integer) args[2];
            density = (Integer) args[3];
            target = (Surface) args[5];
            callback = (VirtualDisplay.Callback) args[6];
            handler = (Handler) args[7];
        } else if (args.length == 3) {
            Object config = args[0];
            if (config.getClass().getName().endsWith("$Builder")) {
                config = Reflect.callMethod(config, "build");
            }
            name = (String) Reflect.callMethod(config, "getName");
            width = (Integer) Reflect.callMethod(config, "getWidth");
            height = (Integer) Reflect.callMethod(config, "getHeight");
            density = (Integer) Reflect.callMethod(config, "getDensityDpi");
            target = (Surface) Reflect.callMethod(config, "getSurface");
            callback = (VirtualDisplay.Callback) args[1];
            handler = (Handler) args[2];
        } else {
            throw new IllegalArgumentException("Unsupported projection overload");
        }
        DisplayManager manager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        if (width <= 0 || height <= 0 || (long) width * height > 16_777_216L) {
            throw new IllegalArgumentException("Invalid or oversized projection");
        }
        ImageReader sink = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
        VirtualDisplay display = null;
        try {
            // Keep the private display active, but never give the compositor the caller's surface.
            display = manager.createVirtualDisplay(name, width, height, density,
                    sink.getSurface(), DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                    callback, handler);
            if (display == null) {
                sink.close();
                return null;
            }
            DISPLAYS.put(display, new BlankFrames(target, client::rule, sink));
            return display;
        } catch (Throwable error) {
            if (display != null) display.release();
            sink.close();
            throw error;
        }
    }

    @SuppressWarnings("unchecked")
    private static void hookPixelCopy(RuleClient client, ClassLoader loader) {
        HookTools.methods("android.view.PixelCopy", loader, "request", chain -> {
            if (!client.rule().security) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            if (args.length == 3 && args[1] instanceof Executor executor && args[2] instanceof Consumer<?> consumer) {
                try {
                    Object request = args[0];
                    Bitmap destination = (Bitmap) HookTools.field(request, "mDest");
                    Object bounds = HookTools.field(request, "mSrcRect", "mSourceInsets");
                    if (destination == null) {
                        int width;
                        int height;
                        if (bounds instanceof Rect rect && !rect.isEmpty()) {
                            width = rect.width();
                            height = rect.height();
                        } else {
                            Context context = client.context();
                            if (context == null) throw new IllegalStateException("PixelCopy has no bounds or Context");
                            width = context.getResources().getDisplayMetrics().widthPixels;
                            height = context.getResources().getDisplayMetrics().heightPixels;
                        }
                        destination = blankBitmap(width, height, client.rule().color());
                    } else destination.eraseColor(client.rule().color());
                    Class<?> resultClass = Reflect.findClass("android.view.PixelCopy$Result", loader);
                    Object result = Reflect.newInstance(resultClass, PixelCopy.SUCCESS, destination);
                    executor.execute(() -> ((Consumer<Object>) consumer).accept(result));
                    return null;
                } catch (Throwable error) {
                    HookTools.logOnce("isolate modern PixelCopy", error);
                    throw new IllegalStateException("Isolated PixelCopy unavailable", error);
                }
            }
            Bitmap bitmap = null;
            PixelCopy.OnPixelCopyFinishedListener callback = null;
            Handler handler = null;
            for (Object arg : args) {
                if (arg instanceof Bitmap value) bitmap = value;
                if (arg instanceof PixelCopy.OnPixelCopyFinishedListener value) callback = value;
                if (arg instanceof Handler value) handler = value;
            }
            if (bitmap == null || callback == null || handler == null) {
                throw new IllegalStateException("Unknown isolated PixelCopy signature");
            }
            PixelCopy.OnPixelCopyFinishedListener listener = callback;
            int status = PixelCopy.SUCCESS;
            try { bitmap.eraseColor(client.rule().color()); }
            catch (Throwable error) { status = PixelCopy.ERROR_DESTINATION_INVALID; }
            int result = status;
            handler.post(() -> listener.onPixelCopyFinished(result));
            return null;
        });
        HookTools.methods("android.view.PixelCopy$Result", loader, "getBitmap", chain -> {
            Object result = chain.proceed();
            if (!client.rule().security || !(result instanceof Bitmap bitmap)) return result;
            try {
                if (bitmap.isMutable()) { bitmap.eraseColor(client.rule().color()); return bitmap; }
                return blankBitmap(bitmap.getWidth(), bitmap.getHeight(), client.rule().color());
            } catch (Throwable error) { return null; }
        });
    }

    private static void hookHardwareScreenshots(RuleClient client, ClassLoader loader) {
        String publicResult = "android.window.ScreenCapture$ScreenCaptureResult";
        if (Reflect.findClassIfExists(publicResult, loader) != null) {
            HookTools.methods(publicResult, loader, "getHardwareBuffer", chain -> {
                Object result = chain.proceed();
                if (!client.rule().security || !(result instanceof HardwareBuffer original)) return result;
                return blankBuffer(original, client.rule().color());
            });
        }
        HookTools.methods("android.view.SurfaceControl", loader, "screenshot", chain -> {
            Object result = chain.proceed();
            if (!client.rule().security || !(result instanceof Bitmap bitmap)) return result;
            try { return blankBitmap(bitmap.getWidth(), bitmap.getHeight(), client.rule().color()); }
            catch (Throwable error) { return null; }
        });
        for (String className : new String[]{
                "android.window.ScreenCaptureInternal$ScreenshotHardwareBuffer",
                "android.window.ScreenCapture$ScreenshotHardwareBuffer",
                "android.view.SurfaceControl$ScreenshotHardwareBuffer",
                "android.accessibilityservice.AccessibilityService$ScreenshotResult"}) {
            try {
                Class<?> type = Reflect.findClassIfExists(className, loader);
                if (type == null) continue;
                Constructor<?> chosen = null;
                for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                    Class<?>[] params = constructor.getParameterTypes();
                    if (params.length > 0 && params[0] == HardwareBuffer.class
                            && (chosen == null || params.length > chosen.getParameterCount())) chosen = constructor;
                }
                if (chosen == null) continue;
                HookTools.hook(chosen, chain -> {
                    if (!client.rule().security || !(chain.getArg(0) instanceof HardwareBuffer original)) return chain.proceed();
                    Object[] args = chain.getArgs().toArray();
                    args[0] = blankBuffer(original, client.rule().color());
                    for (int i = 1; i < args.length; i++) {
                        if (args[i] instanceof Boolean) args[i] = false;
                        if (args[i] instanceof HardwareBuffer) args[i] = null;
                    }
                    original.close();
                    return chain.proceed(args);
                });
            } catch (Throwable error) { HookTools.logOnce(className, error); }
        }
    }

    private static HardwareBuffer blankBuffer(HardwareBuffer original, int color) {
        Bitmap software = null;
        Bitmap hardware = null;
        try {
            software = blankBitmap(original.getWidth(), original.getHeight(), color);
            hardware = software.copy(Bitmap.Config.HARDWARE, false);
            return hardware == null ? null : hardware.getHardwareBuffer();
        } catch (Throwable error) {
            HookTools.logOnce("blank capture buffer", error);
            return null;
        } finally {
            if (software != null) software.recycle();
            if (hardware != null) hardware.recycle();
        }
    }

    private static Bitmap blankBitmap(int width, int height, int color) {
        if (width <= 0 || height <= 0 || (long) width * height > 16_777_216L) {
            throw new IllegalArgumentException("Invalid or oversized capture");
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        return bitmap;
    }
}
