package com.whoiswei.bushinailong.hook;

import org.junit.Test;
import static org.junit.Assert.*;

public final class PreviewArgumentsTest {
    // Mirrors the actual AOSP constructor output, which has no Java mLayer field.
    private static final class LayerCaptureArgs {
        private final long mNativeLayer;
        private final boolean mChildrenOnly;
        LayerCaptureArgs(long pointer, boolean childrenOnly) {
            mNativeLayer = pointer;
            mChildrenOnly = childrenOnly;
        }
    }
    private static final class DisplayCaptureArgs {}
    private static final class Oem {
        private static final class LayerCaptureArgs {
            private final Object mLayer = 42L;
            private final boolean mChildrenOnly = true;
        }
    }

    @Test public void realAospNativeArgumentShapeAllowsOnlyScopedChildren() {
        try (SnapshotScope scope = SnapshotScope.enter(42, 1000)) {
            assertTrue(PreviewArguments.allows(new LayerCaptureArgs(1000, true), layer -> -1));
            assertFalse(PreviewArguments.allows(new LayerCaptureArgs(1000, false), layer -> -1));
            assertFalse(PreviewArguments.allows(new LayerCaptureArgs(1001, true), layer -> -1));
            assertFalse(PreviewArguments.allows(new LayerCaptureArgs(0, true), layer -> -1));
        }
        assertFalse(PreviewArguments.allows(new LayerCaptureArgs(1000, true), layer -> -1));
    }

    @Test public void displayAndUnknownArgumentsCannotBorrowPreviewException() {
        try (SnapshotScope scope = SnapshotScope.enter(42, 1000)) {
            assertFalse(PreviewArguments.allows(new DisplayCaptureArgs(), layer -> 42));
            assertFalse(PreviewArguments.allows(new Object(), layer -> 42));
            assertFalse(PreviewArguments.allows(null, layer -> 42));
        }
    }

    @Test public void javaSurfaceVariantStillUsesLayerIdentity() {
        try (SnapshotScope scope = SnapshotScope.enter(42, 1000)) {
            assertTrue(PreviewArguments.allows(new Oem.LayerCaptureArgs(), layer -> (Long) layer));
            assertFalse(PreviewArguments.allows(new Oem.LayerCaptureArgs(), layer -> -1));
            assertFalse(PreviewArguments.allows(new Oem.LayerCaptureArgs(), layer -> {
                throw new IllegalStateException("surface released");
            }));
        }
    }
}
