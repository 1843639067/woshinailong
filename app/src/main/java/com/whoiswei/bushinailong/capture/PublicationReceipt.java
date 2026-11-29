package com.whoiswei.bushinailong.capture;

/** A void clipboard call is not evidence of a write; only the observed mutation can confirm it. */
public final class PublicationReceipt {
    public static final int UNKNOWN = 0, COPIED = 1, REJECTED = 2;
    private boolean armed, closed;
    private int outcome;
    public synchronized boolean arm() {
        if (armed || closed || outcome != UNKNOWN) return false;
        armed = true; return true;
    }
    public synchronized boolean canWrite() { return armed && !closed && outcome == UNKNOWN; }
    public synchronized void reject() { if (outcome != COPIED) outcome = REJECTED; }
    public synchronized void observe(boolean imageAndOwnerMatch) {
        if (canWrite() && imageAndOwnerMatch) outcome = COPIED;
    }
    public synchronized int outcome() { return outcome; }
    public synchronized void close() { closed = true; }
}
