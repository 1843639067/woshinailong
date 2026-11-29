package com.whoiswei.bushinailong.config;

public final class Rule {
    public static final int ALL_BITS = 255;
    public static final Rule NONE = new Rule(false, false, false, false, false, false);
    public final boolean privacy;
    public final boolean security;
    public final boolean hideCapture;
    public final boolean foreground;
    public final boolean legacyObserver;
    public final boolean white;
    public final boolean disableSecure;
    public final boolean superCapture;

    public Rule(boolean privacy, boolean security, boolean hideCapture, boolean foreground,
                boolean legacyObserver, boolean white) {
        this(privacy, security, hideCapture, foreground, legacyObserver, white, false);
    }

    public Rule(boolean privacy, boolean security, boolean hideCapture, boolean foreground,
                boolean legacyObserver, boolean white, boolean disableSecure) {
        this(privacy, security, hideCapture, foreground, legacyObserver, white, disableSecure, false);
    }

    public Rule(boolean privacy, boolean security, boolean hideCapture, boolean foreground,
                boolean legacyObserver, boolean white, boolean disableSecure, boolean superCapture) {
        this.privacy = privacy;
        this.security = security;
        this.hideCapture = hideCapture;
        this.foreground = foreground;
        this.legacyObserver = hideCapture && legacyObserver;
        this.white = white;
        this.disableSecure = disableSecure && !superCapture;
        this.superCapture = superCapture;
    }

    public boolean enabled() {
        return privacy || security || hideCapture || foreground || disableSecure || superCapture;
    }

    public int color() {
        return white ? 0xffffffff : 0xff000000;
    }

    public int bits() {
        return (privacy ? 1 : 0) | (security ? 2 : 0) | (hideCapture ? 4 : 0)
                | (foreground ? 8 : 0) | (legacyObserver ? 16 : 0) | (white ? 32 : 0)
                | (disableSecure ? 64 : 0) | (superCapture ? 128 : 0);
    }

    public static Rule fromBits(int bits) {
        return new Rule((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0,
                (bits & 8) != 0, (bits & 16) != 0, (bits & 32) != 0, (bits & 64) != 0, (bits & 128) != 0);
    }
}
