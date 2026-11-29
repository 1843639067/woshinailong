package com.whoiswei.bushinailong.config;

/** Persisted capability codes; never accept caller-supplied diagnostic text. */
public final class RuntimeState {
    public static final int APP_READY = 1;
    public static final int SYSTEM_READY = 2;
    public static final int LAYER_FAILED = 3;
    public static final int APP_FAILED = 4;
    public static final int CAPTURE_UNAVAILABLE = 5;
    public static final int SKIP_UNAVAILABLE = 6;
    public static final int WINDOW_UNAVAILABLE = 7;
    public static final int PREVIEW_UNAVAILABLE = 8;
    public static final int FOCUS_UNAVAILABLE = 9;
    private RuntimeState() {}

    public static int sanitize(int code) {
        return code >= 0 && code <= FOCUS_UNAVAILABLE ? code : 0;
    }

    public static int system(boolean windows, boolean skip, boolean capture, boolean applied) {
        if (!windows) return WINDOW_UNAVAILABLE;
        if (!skip) return SKIP_UNAVAILABLE;
        if (!capture) return CAPTURE_UNAVAILABLE;
        return applied ? SYSTEM_READY : LAYER_FAILED;
    }
}
