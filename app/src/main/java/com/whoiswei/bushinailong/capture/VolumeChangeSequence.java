package com.whoiswei.bushinailong.capture;

import java.util.HashMap;
import java.util.Map;

/** Per-stream volume changes, scoped to one real foreground owner. */
public final class VolumeChangeSequence {
    private static final int MAX_STREAM = 32;
    private final Map<Integer, Stream> streams = new HashMap<>();
    private String owner;
    private long lastTime = -1;
    private static final class Stream {
        int index, previous = -1, value = -1, device;
        long first, last = -1;
    }
    public synchronized boolean change(String foreground, int stream, int previous, int value, long time) {
        return change(foreground, stream, 0, previous, value, time);
    }
    public synchronized boolean change(String foreground, int stream, int device, int previous, int value, long time) {
        if (foreground == null || foreground.isEmpty() || stream < 0 || stream >= MAX_STREAM
                || previous < 0 || value < 0 || time < 0 || (lastTime >= 0 && time < lastTime)) {
            reset(); return false;
        }
        if (!foreground.equals(owner)) { reset(); owner = foreground; }
        lastTime = time;
        if (previous == value) return false;
        Stream state = streams.computeIfAbsent(stream, key -> new Stream());
        if (device == state.device && previous == state.previous && value == state.value) return false;
        if (state.index != 0 && (time - state.last > VolumeSequence.MAX_GAP
                || time - state.first > VolumeSequence.MAX_TOTAL || previous != state.value || device != state.device)) state.index = 0;
        if (state.index == 0) state.first = time;
        if (value > previous) {
            if (state.index >= 3) state.first = time;
            state.index = state.index < 2 ? state.index + 1 : state.index == 2 ? 2 : 1;
        } else state.index = state.index >= 2 ? state.index + 1 : 0;
        state.previous = previous; state.value = value; state.last = time; state.device = device;
        if (state.index == 4) {
            // Aliased streams may notify for the same adjustment. Clear all before returning one trigger.
            reset(); return true;
        }
        return false;
    }
    public synchronized void reset() { streams.clear(); owner = null; lastTime = -1; }
}
