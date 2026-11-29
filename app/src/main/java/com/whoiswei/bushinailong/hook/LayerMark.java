package com.whoiswei.bushinailong.hook;

/** Tracks the native layer, never the identity of a reusable Java SurfaceControl wrapper. */
final class LayerMark {
    private long layerId = -1;
    private boolean applied;

    boolean needsApply(long currentId, boolean required) {
        if (currentId != layerId) {
            layerId = currentId;
            applied = false;
        }
        // Retry on an unknown ROM rather than cache an unverifiable layer identity.
        return currentId < 0 ? required || applied : required != applied;
    }

    void committed(boolean value) { applied = value; }
}
