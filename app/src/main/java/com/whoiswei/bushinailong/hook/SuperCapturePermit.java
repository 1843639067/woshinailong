package com.whoiswei.bushinailong.hook;

/** Only the exact private capture arguments on this thread may bypass privacy exclusions. */
final class SuperCapturePermit implements AutoCloseable {
    private static final ThreadLocal<SuperCapturePermit> ACTIVE = new ThreadLocal<>();
    private final Object args;
    private final SuperCapturePermit previous;
    private SuperCapturePermit(Object args) {
        if (args == null) throw new IllegalArgumentException("Missing capture arguments");
        this.args = args; previous = ACTIVE.get(); ACTIVE.set(this);
    }
    static SuperCapturePermit enter(Object args) { return new SuperCapturePermit(args); }
    static boolean allows(Object args) { return ACTIVE.get() != null && ACTIVE.get().args == args; }
    @Override public void close() {
        if (ACTIVE.get() != this) throw new IllegalStateException("Capture permit closed out of order");
        if (previous == null) ACTIVE.remove(); else ACTIVE.set(previous);
    }
}
