package com.whoiswei.bushinailong.hook;

import android.view.SurfaceControl;
import java.lang.reflect.Method;
import java.util.List;
import io.github.libxposed.api.XposedInterface;

/** Per-call exclusions with deterministic cleanup even when the captured method throws. */
final class CaptureExclusions {
    private static final ThreadLocal<Frame> ACTIVE = new ThreadLocal<>();
    private CaptureExclusions() {}

    static boolean install(ClassLoader loader) {
        CaptureApi api = CaptureApi.find(name -> Reflect.findClassIfExists(name, loader));
        if (api == null) {
            HookTools.logOnce("capture API unavailable", new IllegalStateException("No compatible capture owner"));
            return false;
        }
        String owner = api.owner.getName();
        if (api.hasExcludeGetter()) {
            if (!HookTools.methods(api.args.getName(), loader, "getNativeExcludeLayers", chain -> {
                Object result = chain.proceed();
                Frame frame = ACTIVE.get();
                return frame != null && frame.pointers.length != 0
                        ? CaptureArguments.append((long[]) result, frame.pointers) : result;
            })) return false;
            boolean display = api.hasEntry("captureDisplay")
                    && HookTools.methods(owner, loader, "captureDisplay", modernCallback());
            if (api.hasEntry("captureDisplayInternal")) {
                display |= HookTools.methods(owner, loader, "captureDisplayInternal", modernCallback());
            }
            boolean layers = HookTools.methods(owner, loader, "captureLayers", modernCallback());
            HookTools.log("Isolation: capture owner=" + owner + " display=" + display + " layers=" + layers);
            return display && layers;
        }
        // Android 12 capture argument compatibility, independent of the Xposed API version.
        return HookTools.methods(owner, loader, "captureLayers", android12Callback());
    }

    private static XposedInterface.Hooker modernCallback() {
        return chain -> {
            if (ACTIVE.get() != null || chain.getArgs().isEmpty() || chain.getArg(0) == null
                    || !chain.getArg(0).getClass().getSimpleName().endsWith("CaptureArgs")
                    || TaskPreviewCapture.allows(chain.getArg(0))
                    || SuperCapturePermit.allows(chain.getArg(0))) return chain.proceed();
            Frame frame;
            try { frame = new Frame(); }
            catch (Throwable error) {
                SystemPrivacy.failed("prepare capture exclusions", error);
                return chain.proceed(); // Persistent task protection is still active.
            }
            ACTIVE.set(frame);
            try { return chain.proceed(); }
            finally { ACTIVE.remove(); frame.close(); }
        };
    }

    private static XposedInterface.Hooker android12Callback() {
        return chain -> {
            if (!(chain.getExecutable() instanceof Method method) || method.getReturnType() != int.class
                    || chain.getArgs().isEmpty() || chain.getArg(0) == null
                    || !chain.getArg(0).getClass().getSimpleName().equals("LayerCaptureArgs")
                    || TaskPreviewCapture.allows(chain.getArg(0))
                    || SuperCapturePermit.allows(chain.getArg(0))) return chain.proceed();
            Frame frame;
            CaptureArguments change;
            try { frame = new Frame(); }
            catch (Throwable error) {
                SystemPrivacy.failed("prepare Android 12 capture exclusions", error);
                return chain.proceed();
            }
            try {
                if (frame.pointers.length == 0) return chain.proceed();
                try { change = new CaptureArguments(chain.getArg(0), frame.pointers); }
                catch (Throwable error) {
                    SystemPrivacy.failed("prepare Android 12 capture arguments", error);
                    return chain.proceed();
                }
                try { return chain.proceed(); }
                finally { change.close(); }
            } finally { frame.close(); }
        };
    }

    private static final class Frame implements AutoCloseable {
        final List<SurfaceControl> copies;
        final long[] pointers;

        Frame() {
            copies = SystemPrivacy.captureLayers();
            try {
                pointers = new long[copies.size()];
                for (int i = 0; i < pointers.length; i++) {
                    pointers[i] = Reflect.getLongField(copies.get(i), "mNativeObject");
                }
            } catch (Throwable error) {
                close();
                throw error;
            }
        }

        @Override public void close() {
            for (SurfaceControl copy : copies) copy.release();
        }
    }
}
