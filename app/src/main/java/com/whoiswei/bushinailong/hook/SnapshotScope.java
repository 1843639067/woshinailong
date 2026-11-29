package com.whoiswei.bushinailong.hook;

/** Identifies only the layer currently being captured by the system snapshot controller. */
final class SnapshotScope implements AutoCloseable {
    private static final ThreadLocal<SnapshotScope> ACTIVE = new ThreadLocal<>();
    private final SnapshotScope previous;
    private final long layerId;
    private final long nativePointer;

    private SnapshotScope(long layerId, long nativePointer) {
        this.layerId = layerId;
        this.nativePointer = nativePointer;
        previous = ACTIVE.get();
        ACTIVE.set(this);
    }

    static SnapshotScope enter(long layerId) {
        return enter(layerId, 0);
    }

    static SnapshotScope enter(long layerId, long nativePointer) {
        return new SnapshotScope(layerId, nativePointer);
    }

    static boolean matchesNative(long nativePointer) {
        SnapshotScope scope = ACTIVE.get();
        return nativePointer != 0 && scope != null && scope.nativePointer == nativePointer;
    }

    static boolean matches(long layerId) {
        SnapshotScope scope = ACTIVE.get();
        return layerId >= 0 && scope != null && scope.layerId == layerId;
    }

    @Override public void close() {
        if (ACTIVE.get() != this) throw new IllegalStateException("Snapshot scope closed out of order");
        if (previous == null) ACTIVE.remove();
        else ACTIVE.set(previous);
    }
}
