package com.whoiswei.bushinailong.hook;

import android.annotation.SuppressLint;
import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.hardware.HardwareBuffer;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import com.whoiswei.bushinailong.capture.SuperCaptureProvider;
import com.whoiswei.bushinailong.capture.SuperCaptureStatus;
import com.whoiswei.bushinailong.capture.VolumeSequence;
import com.whoiswei.bushinailong.BuildConfig;

/** Physical volume sequence -> isolated foreground layer PNG -> module-owned clipboard URI. */
final class SuperScreenshot {
    private static final VolumeSequence SEQUENCE = new VolumeSequence();
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static final AtomicBoolean STATUS_PENDING = new AtomicBoolean();
    private static final AtomicBoolean INITIALIZE_PENDING = new AtomicBoolean();
    private static final AtomicLong FOCUS_REVISION = new AtomicLong();
    private static final Handler WORKER = worker();
    @SuppressLint("StaticFieldLeak") // System context has the lifetime of this injected system_server.
    private static volatile Context context;
    private static volatile Object wm;
    private static volatile SuperCaptureApi api;
    private static volatile SystemVolumeMonitor volumeMonitor;
    private static volatile boolean keyHook;
    private static volatile boolean volumeFocusHook;
    private static volatile boolean volumeChangeHook;
    private static volatile boolean statusReported;
    private static long lastTrigger = -2000;
    private SuperScreenshot() {}
    private static Handler worker() {
        HandlerThread thread = new HandlerThread("BushiNailongSuperScreenshot"); thread.start();
        return new Handler(thread.getLooper());
    }
    static void install(ClassLoader loader) {
        api = SuperCaptureApi.find(loader);
        SuperClipboardPublication.install(loader);
        volumeChangeHook = SystemVolumeMonitor.install(loader, FOCUS_REVISION::get, change -> {
            SystemVolumeMonitor monitor = volumeMonitor;
            if (monitor != null) monitor.changed(change);
        });
        boolean focusRelays = SuperScreenshotInput.deoptimizeFocusCallers(loader);
        for (String owner : new String[]{"com.android.server.wm.DisplayContent", "com.android.server.wm.WindowManagerService"}) {
            if (!focusRelays) break;
            Class<?> type = Reflect.findClassIfExists(owner, loader);
            if (type == null) continue;
            for (Method method : type.getDeclaredMethods()) {
                if (!method.getName().equals("updateFocusedWindowLocked") || method.getReturnType() != boolean.class) continue;
                try {
                    HookTools.hook(method, chain -> {
                        Object result = chain.proceed();
                        if (Boolean.TRUE.equals(result)) {
                            FOCUS_REVISION.incrementAndGet();
                            SystemVolumeMonitor monitor = volumeMonitor;
                            if (monitor != null) monitor.focusChanged();
                            SEQUENCE.reset();
                        }
                        return result;
                    });
                    volumeFocusHook = true;
                } catch (Throwable error) { HookTools.logOnce("install real foreground volume monitoring", error); }
            }
            if (volumeFocusHook) break;
        }
        int injectedFlag = 0;
        try { injectedFlag = SuperScreenshotInput.injectedFlag(loader); }
        catch (Throwable error) { HookTools.logOnce("read super screenshot input injection flag", error); }
        int rejectInjected = injectedFlag;
        for (String owner : new String[]{"com.android.server.input.InputManagerService",
                "com.android.server.wm.InputManagerCallback", "com.android.server.policy.PhoneWindowManager"}) {
            if (rejectInjected == 0) break;
            Class<?> type = Reflect.findClassIfExists(owner, loader);
            if (type == null) continue;
            for (Method method : type.getDeclaredMethods()) {
            if (!method.getName().equals("interceptKeyBeforeQueueing") || method.getParameterCount() != 2
                    || method.getParameterTypes()[0] != KeyEvent.class || method.getParameterTypes()[1] != int.class) continue;
            try {
                HookTools.hook(method, chain -> {
                    // Snapshot before OEM policy can mutate or cancel the delivered event.
                    SuperScreenshotInput.Event event = null;
                    try {
                        event = SuperScreenshotInput.snapshot((KeyEvent) chain.getArg(0),
                                ((Number) chain.getArg(1)).intValue(), rejectInjected);
                    } catch (Throwable error) { HookTools.logOnce("read super screenshot key event", error); }
                    Object result;
                    try { result = chain.proceed(); }
                    catch (Throwable error) { SEQUENCE.reset(); throw error; }
                    try {
                        if (context == null && INITIALIZE_PENDING.compareAndSet(false, true)) {
                            Object callback = chain.getThisObject();
                            WORKER.post(() -> {
                                try { initialize(callback); }
                                catch (Throwable error) { HookTools.logOnce("deferred super screenshot initialization", error); }
                                finally { INITIALIZE_PENDING.set(false); }
                            });
                        }
                        // No Binder, WMS lock or GPU work on the input delivery thread.
                        if (!keyHook || event == null) SEQUENCE.reset();
                        else if (SEQUENCE.event(event.key(), event.action(), event.repeat(), event.canceled(),
                                event.time(), event.device())) trigger(event.time(), "physical-key", null, FOCUS_REVISION.get());
                    } catch (Throwable error) { SEQUENCE.reset(); HookTools.logOnce("super screenshot volume gesture", error); }
                    return result; // Never consume or alter ordinary volume-key policy.
                });
                keyHook = true;
                HookTools.log("Super screenshot input boundary=" + owner);
            } catch (Throwable error) { HookTools.logOnce("install super screenshot volume hook", error); }
            }
            if (keyHook) break; // Hook one delivery boundary, never count both relay and policy.
        }
        HookTools.methods("com.android.server.policy.PhoneWindowManager", loader, "init", chain -> {
            Object result = chain.proceed();
            try { initialize(chain.getThisObject()); }
            catch (Throwable error) { HookTools.logOnce("initialize super screenshot", error); }
            return result;
        });
        HookTools.log("Super screenshot input hook=" + keyHook + " capture API=" + (api != null)
                + " clipboard guard=" + SuperClipboardPublication.supported() + " real focus hook=" + volumeFocusHook);
    }
    private static synchronized void initialize(Object policy) {
        if (context != null && wm != null) return;
        Object service = SuperScreenshotInput.windowManager(policy);
        if (service == null) service = SuperScreenshotInput.windowManager(SystemPrivacy.service());
        Object value = HookTools.field(service, "mContext");
        if (!(value instanceof Context system) || HookTools.field(service, "mGlobalLock") == null) return;
        context = system; wm = service;
        SystemPrivacy.rememberService(service);
        if (volumeFocusHook && volumeChangeHook) {
            try {
                volumeMonitor = new SystemVolumeMonitor(() -> ForegroundCapture.selectedPackage(wm),
                        FOCUS_REVISION::get, (time, owner, revision) -> trigger(time, "system-volume", owner, revision));
                volumeMonitor.refresh();
            } catch (Throwable error) { HookTools.logOnce("initialize system volume monitor", error); }
        }
        HookTools.log("Super screenshot initialized version=" + BuildConfig.VERSION_CODE
                + " system volume monitor=" + (volumeMonitor != null));
        refreshStatus();
    }
    static void refreshStatus() {
        SystemVolumeMonitor monitor = volumeMonitor;
        if (monitor != null) monitor.refresh();
        if (context == null || statusReported || !STATUS_PENDING.compareAndSet(false, true)) return;
        WORKER.post(() -> {
            try { statusReported = report(null, volumeFocusHook && (keyHook || volumeMonitor != null) && api != null && SuperClipboardPublication.supported()
                    ? SuperCaptureStatus.READY : SuperCaptureStatus.UNAVAILABLE); }
            finally { STATUS_PENDING.set(false); }
        });
    }
    private static boolean unlocked() {
        Context system = context;
        if (system == null) return false;
        PowerManager power = system.getSystemService(PowerManager.class);
        KeyguardManager keyguard = system.getSystemService(KeyguardManager.class);
        return power != null && power.isInteractive() && keyguard != null && !keyguard.isDeviceLocked() && !keyguard.isKeyguardLocked();
    }
    private static synchronized boolean trigger(long eventTime, String source, String expectedPackage, long focusRevision) {
        if (focusRevision != FOCUS_REVISION.get() || eventTime - lastTrigger < 1200
                || !BUSY.compareAndSet(false, true)) return false;
        lastTrigger = eventTime;
        SEQUENCE.reset();
        SystemVolumeMonitor monitor = volumeMonitor;
        if (monitor != null) monitor.resetGesture();
        WORKER.post(() -> {
            try { capture(eventTime, source, expectedPackage, focusRevision); }
            finally { BUSY.set(false); }
        });
        return true;
    }
    private static void capture(long eventTime, String source, String expectedPackage, long focusRevision) {
        ForegroundCapture target = null;
        Bitmap hardware = null, pixels = null;
        HardwareBuffer buffer = null;
        Object result = null;
        String token = null, pkg = null;
        long identity = Binder.clearCallingIdentity();
        try {
            HookTools.log("Super screenshot volume gesture received source=" + source + " version=" + BuildConfig.VERSION_CODE
                    + " initialized=" + (context != null && wm != null) + " capture API=" + (api != null)
                    + " clipboard guard=" + SuperClipboardPublication.supported());
            if (context == null || wm == null || api == null || !volumeFocusHook || !SuperClipboardPublication.supported()) {
                report(null, SuperCaptureStatus.UNAVAILABLE); return;
            }
            long age = SystemClock.uptimeMillis() - eventTime;
            if (!unlocked() || age < 0 || age > 8000) {
                HookTools.log("Super screenshot skipped: locked or expired input"); return;
            }
            target = ForegroundCapture.obtain(wm);
            if (target == null) {
                HookTools.log("Super screenshot skipped: no eligible selected real foreground"); return;
            }
            pkg = target.pkg;
            if (focusRevision != FOCUS_REVISION.get() || (expectedPackage != null && !expectedPackage.equals(pkg))) {
                report(pkg, SuperCaptureStatus.STALE); return;
            }
            HookTools.log("Super screenshot real foreground package=" + pkg + " uid=" + target.uid);
            // Read the authoritative selection before requesting pixels, not only before publishing.
            Bundle begin = new Bundle(); begin.putInt("uid", target.uid);
            Bundle reply = context.getContentResolver().call(SuperCaptureProvider.URI, "begin", pkg, begin);
            if (reply == null || (token = reply.getString("token")) == null) throw new IllegalStateException("Capture storage unavailable");
            int publisherUid = reply.getInt("publisherUid", -1);
            if (publisherUid <= 0 || publisherUid >= 100000) throw new IllegalStateException("Invalid clipboard publisher UID");
            if (!token.matches("[a-f0-9]{32}")) throw new IllegalStateException("Invalid capture storage token");
            Uri pending = Uri.parse(reply.getString("uri", ""));
            Uri expected = SuperCaptureProvider.URI.buildUpon().appendPath("pending").appendPath(token).build();
            if (!expected.equals(pending)) throw new IllegalStateException("Capture descriptor owner mismatch");
            if (!valid(target, eventTime, focusRevision)) { report(pkg, SuperCaptureStatus.STALE); return; }
            result = api.capture(target.root, target.crop, target.uid);
            if (result == null) throw new IllegalStateException("SurfaceFlinger returned no layer capture");
            buffer = (HardwareBuffer) Reflect.callMethod(result, "getHardwareBuffer");
            if (buffer == null || (buffer.getUsage() & HardwareBuffer.USAGE_PROTECTED_CONTENT) != 0
                    || !SuperCaptureStatus.supportedSize(buffer.getWidth(), buffer.getHeight())) {
                throw new IllegalStateException("Captured buffer unavailable or protected");
            }
            ColorSpace color = (ColorSpace) Reflect.callMethod(result, "getColorSpace");
            hardware = Bitmap.wrapHardwareBuffer(buffer, color);
            if (hardware == null) throw new IllegalStateException("Cannot wrap layer capture");
            pixels = hardware.copy(Bitmap.Config.ARGB_8888, false);
            if (pixels == null) throw new IllegalStateException("Cannot copy layer capture");
            if (!valid(target, eventTime, focusRevision)) { report(pkg, SuperCaptureStatus.STALE); return; }
            try (ParcelFileDescriptor descriptor = context.getContentResolver().openFileDescriptor(pending, "w")) {
                if (descriptor == null) throw new IllegalStateException("Capture descriptor missing");
                try (OutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(descriptor)) {
                    if (!pixels.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IllegalStateException("PNG encoding failed");
                }
            }
            if (!valid(target, eventTime, focusRevision)) { report(pkg, SuperCaptureStatus.STALE); return; }
            reply = context.getContentResolver().call(SuperCaptureProvider.URI, "prepare", token, null);
            if (reply == null || !reply.getBoolean("prepared")) throw new IllegalStateException("PNG preparation failed");
            // Recheck AFTER PNG validation/commit, then check again at the clipboard's actual mutation boundary.
            if (!valid(target, eventTime, focusRevision)) { report(pkg, SuperCaptureStatus.STALE); return; }
            Uri image = SuperCaptureProvider.URI.buildUpon().appendPath("image").appendPath(token).build();
            ForegroundCapture capturedSource = target;
            try (SuperClipboardPublication.Publication authority = SuperClipboardPublication.register(
                    image, publisherUid, () -> valid(capturedSource, eventTime, focusRevision))) {
                Bundle publication = new Bundle(); publication.putBinder("authority", authority);
                reply = context.getContentResolver().call(SuperCaptureProvider.URI, "publish", token, publication);
                if (reply == null) throw new IllegalStateException("Clipboard publication reply missing");
                if (reply.getBoolean("copied")) {
                    token = null;
                    HookTools.log("Super screenshot clipboard write confirmed package=" + pkg);
                } else if (reply.getBoolean("stale")) report(pkg, SuperCaptureStatus.STALE);
                else if (reply.getBoolean("unconfirmed")) report(pkg, SuperCaptureStatus.UNCONFIRMED);
                else throw new IllegalStateException("Clipboard publication failed");
            }
        } catch (Throwable error) {
            HookTools.logOnce("super screenshot capture/publish", error);
            if (pkg != null) report(pkg, SuperCaptureStatus.FAILED);
        } finally {
            if (token != null) try { context.getContentResolver().call(SuperCaptureProvider.URI, "abort", token, null); }
                catch (Throwable error) { HookTools.logOnce("abort pending super capture", error); }
            try {
                recycle(pixels); recycle(hardware); close(buffer);
                Object gainmap = HookTools.field(result, "mGainmap");
                if (gainmap instanceof HardwareBuffer extra && extra != buffer) close(extra);
                if (target != null) try { target.close(); }
                    catch (Throwable error) { HookTools.logOnce("release foreground capture", error); }
            } finally { Binder.restoreCallingIdentity(identity); }
        }
    }
    private static boolean valid(ForegroundCapture target, long eventTime, long focusRevision) {
        long age = SystemClock.uptimeMillis() - eventTime;
        return focusRevision == FOCUS_REVISION.get() && unlocked() && age >= 0 && age <= 8000
                && target.stillForeground(wm) && focusRevision == FOCUS_REVISION.get();
    }
    private static void recycle(Bitmap bitmap) {
        if (bitmap != null) try { bitmap.recycle(); } catch (Throwable error) { HookTools.logOnce("release capture bitmap", error); }
    }
    private static void close(HardwareBuffer buffer) {
        if (buffer != null) try { buffer.close(); } catch (Throwable error) { HookTools.logOnce("release capture buffer", error); }
    }
    private static boolean report(String pkg, int code) {
        Context system = context;
        if (system == null) return false;
        try {
            Bundle values = new Bundle(); values.putInt("code", code);
            values.putInt("version", BuildConfig.VERSION_CODE);
            return system.getContentResolver().call(SuperCaptureProvider.URI, "status", pkg, values) != null;
        } catch (Throwable error) { HookTools.logOnce("super screenshot status", error); return false; }
    }
}
