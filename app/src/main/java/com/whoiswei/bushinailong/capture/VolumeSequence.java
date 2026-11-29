package com.whoiswei.bushinailong.capture;

/** Four short, released presses; some phones use separate devices for up and down. */
public final class VolumeSequence {
    public static final int UP = 24, DOWN = 25, PRESS = 0, RELEASE = 1;
    public static final long MAX_GAP = 1000, MAX_HOLD = 650, MAX_TOTAL = 3500;
    private int index, pressed, pressDevice;
    private int upDevice = -1, downDevice = -1;
    private long pressedAt, firstAt, lastRelease = -1, lastEvent = -1;

    public synchronized boolean event(int key, int action, int repeat, boolean cancelled,
                                      long time, int device) {
        if (time < 0 || device < 0 || cancelled || (lastEvent >= 0 && time < lastEvent)) {
            reset(); return false;
        }
        if (key != UP && key != DOWN) {
            if (action == PRESS) reset();
            return false;
        }
        if (repeat != 0) { reset(); return false; }
        if (index != 0 && ((key == UP && upDevice >= 0 && device != upDevice)
                || (key == DOWN && downDevice >= 0 && device != downDevice) || time - lastRelease > MAX_GAP
                || time - firstAt > MAX_TOTAL)) reset();
        lastEvent = time;
        if (action == PRESS) {
            if (pressed != 0) { reset(); lastEvent = time; }
            pressed = key; pressDevice = device; pressedAt = time;
            return false;
        }
        if (action != RELEASE) { reset(); return false; }
        if (pressed == 0) return false; // A duplicate release is never an additional press.
        if (pressed != key || pressDevice != device || time - pressedAt > MAX_HOLD) {
            reset(); return false;
        }
        pressed = 0;
        if (index == 0) firstAt = time;
        if (key == UP) {
            upDevice = device;
            if (index >= 3) { firstAt = time; downDevice = -1; }
            index = index < 2 ? index + 1 : index == 2 ? 2 : 1;
        } else {
            index = index >= 2 ? index + 1 : 0;
            if (index != 0) downDevice = device;
        }
        lastRelease = time;
        if (index == 4) { reset(); return true; }
        if (index == 0) { firstAt = 0; lastRelease = -1; upDevice = -1; downDevice = -1; }
        return false;
    }

    public synchronized void reset() {
        index = 0; pressed = 0; firstAt = 0; lastRelease = -1; lastEvent = -1;
        upDevice = -1; downDevice = -1;
    }
}
