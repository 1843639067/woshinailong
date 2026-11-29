package com.whoiswei.bushinailong.capture;

public final class SuperCaptureStatus {
    public static final int READY = 1, COPIED = 2, FAILED = 3, UNAVAILABLE = 4, STALE = 5, UNCONFIRMED = 6;
    public static final long MAX_PIXELS = 16_000_000;
    public static final long MAX_BYTES = 32L * 1024 * 1024;
    private SuperCaptureStatus() {}
    public static int sanitize(int value) { return value >= READY && value <= UNCONFIRMED ? value : FAILED; }
    public static boolean supportedSize(int width, int height) {
        return width > 0 && height > 0 && (long) width * height <= MAX_PIXELS;
    }
}
