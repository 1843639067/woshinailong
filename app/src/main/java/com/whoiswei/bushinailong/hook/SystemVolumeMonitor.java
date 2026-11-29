package com.whoiswei.bushinailong.hook;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import com.whoiswei.bushinailong.capture.VolumeChangeSequence;

/** Observe committed AudioService changes only while a selected app owns real WMS focus. */
final class SystemVolumeMonitor {
    record Change(int stream, int previous, int value, int device, long time, long revision) {}
    interface Trigger { boolean request(long time, String owner, long focusRevision); }
    private final Handler handler;
    private final Supplier<String> foreground;
    private final LongSupplier revision;
    private final Trigger trigger;
    private final VolumeChangeSequence sequence = new VolumeChangeSequence();
    private long observedRevision;
    private volatile String owner;
    private volatile boolean active;
    private SystemVolumeMonitor(Supplier<String> foreground, LongSupplier revision, Trigger trigger, Handler handler) {
        this.foreground = foreground; this.revision = revision; this.trigger = trigger; this.handler = handler;
    }
    SystemVolumeMonitor(Supplier<String> foreground, LongSupplier revision, Trigger trigger) {
        this(foreground, revision, trigger, volumeHandler());
    }
    private static Handler volumeHandler() {
        HandlerThread thread = new HandlerThread("BushiNailongSystemVolume"); thread.start();
        return new Handler(thread.getLooper());
    }
    static boolean install(ClassLoader loader, LongSupplier revision, Consumer<Change> observer) {
        try {
            Class<?> audio = Reflect.findClass("com.android.server.audio.AudioService", loader);
            Method update = null;
            for (Method method : audio.getDeclaredMethods()) {
                if (!method.getName().equals("sendVolumeUpdate") || method.getReturnType() != void.class) continue;
                Class<?>[] types = method.getParameterTypes();
                if (types.length != 4 && types.length != 5) continue;
                boolean integers = true;
                for (Class<?> type : types) integers &= type == int.class;
                if (integers && (update == null || types.length > update.getParameterCount())) update = method;
            }
            if (update == null) throw new IllegalStateException("AudioService volume update unavailable");
            // Verified SDK 37 callers; deoptimize legacy overloads/relays as well.
            for (Method method : audio.getDeclaredMethods()) {
                String name = method.getName();
                if (!(name.equals("adjustStreamVolume") || name.equals("setStreamVolume")
                        || name.equals("onUnmuteStreamOnSingleVolDevice") || name.equals("sendVolumeUpdate"))) continue;
                if (!HookTools.api().deoptimize(method)) throw new IllegalStateException("Audio volume caller deoptimization rejected: " + method);
            }
            HookTools.hook(update, chain -> {
                Change change = null;
                try {
                    // Both verified shapes begin streamType, oldIndex, index, flags; SDK 37 appends device.
                    int stream = ((Number) chain.getArg(0)).intValue();
                    int before = ((Number) chain.getArg(1)).intValue(), after = ((Number) chain.getArg(2)).intValue();
                    int device = chain.getArgs().size() == 5 ? ((Number) chain.getArg(4)).intValue() : 0;
                    change = new Change(stream, before, after, device, SystemClock.uptimeMillis(), revision.getAsLong());
                } catch (Throwable error) { HookTools.logOnce("read actual AudioService volume change", error); }
                Object result = chain.proceed();
                if (change != null && change.previous() != change.value()) {
                    try { observer.accept(change); }
                    catch (Throwable error) { HookTools.logOnce("observe actual AudioService volume change", error); }
                }
                return result;
            });
            HookTools.log("Super screenshot AudioService volume hook=" + update);
            return true;
        } catch (Throwable error) { HookTools.logOnce("install AudioService volume monitor", error); return false; }
    }
    boolean active() { return active; }
    void refresh() { handler.post(this::safeRefresh); }
    void focusChanged() { refresh(); }
    void resetGesture() {
        if (Looper.myLooper() == handler.getLooper()) sequence.reset();
        else handler.post(sequence::reset);
    }
    void changed(Change change) {
        handler.post(() -> {
            try {
                // Focus may arrive before the selected window becomes visible. Re-read at the
                // actual audio change so an initially inactive monitor can recover without
                // requiring another focus switch. The pre-operation epoch still rejects stale events.
                if (change.revision() != revision.getAsLong() || !refreshNow() || !active
                        || change.revision() != revision.getAsLong()) {
                    sequence.reset(); return;
                }
                String selected = owner;
                if (sequence.change(owner, change.stream(), change.device(), change.previous(), change.value(), change.time())) {
                    String current = foreground.get();
                    if (change.revision() == revision.getAsLong() && selected.equals(current)) {
                        trigger.request(change.time(), selected, change.revision());
                    }
                }
            } catch (Throwable error) { sequence.reset(); HookTools.logOnce("actual system volume screenshot gesture", error); }
        });
    }
    private void safeRefresh() {
        try { refreshNow(); }
        catch (Throwable error) { active = false; sequence.reset(); HookTools.logOnce("refresh foreground volume monitor", error); }
    }
    private boolean refreshNow() {
        long epoch = revision.getAsLong();
        String current = foreground.get();
        if (epoch != revision.getAsLong()) { sequence.reset(); refresh(); return false; }
        if (epoch != observedRevision || !Objects.equals(owner, current)) {
            sequence.reset(); observedRevision = epoch; owner = current;
        }
        boolean enabled = current != null;
        if (enabled != active) HookTools.log(enabled
                ? "Super screenshot system volume monitor active real foreground=" + current
                : "Super screenshot system volume monitor paused");
        active = enabled;
        return true;
    }
}
