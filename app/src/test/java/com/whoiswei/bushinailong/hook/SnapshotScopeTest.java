package com.whoiswei.bushinailong.hook;

import org.junit.Test;
import static org.junit.Assert.*;

public final class SnapshotScopeTest {
    @Test public void androidNativePointerIsNotConfusedWithLayerId() {
        try (SnapshotScope scope = SnapshotScope.enter(42, 0x123400L)) {
            assertTrue(SnapshotScope.matchesNative(0x123400L));
            assertFalse(SnapshotScope.matchesNative(42));
            assertFalse(SnapshotScope.matches(0x123400L));
            assertFalse(SnapshotScope.matchesNative(0));
        }
        assertFalse(SnapshotScope.matchesNative(0x123400L));
    }

    @Test public void nativeOnlyRomAndNestedCapturesRestoreThePointer() {
        try (SnapshotScope outer = SnapshotScope.enter(-1, 1000)) {
            assertFalse(SnapshotScope.matches(-1));
            assertTrue(SnapshotScope.matchesNative(1000));
            try (SnapshotScope inner = SnapshotScope.enter(2, 2000)) {
                assertFalse(SnapshotScope.matchesNative(1000));
                assertTrue(SnapshotScope.matchesNative(2000));
            }
            assertTrue(SnapshotScope.matchesNative(1000));
        }
    }

    @Test public void nativePointerScopeDoesNotEscapeToConcurrentCaptures() throws Exception {
        boolean[] allowed = {true};
        try (SnapshotScope scope = SnapshotScope.enter(2, 1000)) {
            Thread capture = new Thread(() -> allowed[0] = SnapshotScope.matchesNative(1000));
            capture.start();
            capture.join();
            assertFalse(allowed[0]);
        }
    }

    @Test public void ordinaryCapturesAndUnknownLayersAreNeverTrusted() {
        assertFalse(SnapshotScope.matches(10));
        try (SnapshotScope scope = SnapshotScope.enter(-1)) {
            assertFalse(SnapshotScope.matches(-1));
            assertFalse(SnapshotScope.matches(10));
        }
    }

    @Test public void exceptionRestoresOrdinaryScreenshotProtection() {
        assertThrows(IllegalArgumentException.class, () -> {
            try (SnapshotScope scope = SnapshotScope.enter(10)) {
                assertTrue(SnapshotScope.matches(10));
                assertFalse(SnapshotScope.matches(20));
                throw new IllegalArgumentException("Snapshot failed");
            }
        });
        assertFalse(SnapshotScope.matches(10));
    }

    @Test public void nestedSnapshotRestoresItsOuterRoot() {
        try (SnapshotScope outer = SnapshotScope.enter(10)) {
            try (SnapshotScope inner = SnapshotScope.enter(20)) {
                assertTrue(SnapshotScope.matches(20));
                assertFalse(SnapshotScope.matches(10));
            }
            assertTrue(SnapshotScope.matches(10));
            assertFalse(SnapshotScope.matches(20));
        }
        assertFalse(SnapshotScope.matches(10));
    }

    @Test public void concurrentScreenshotThreadCannotUsePreviewException() throws Exception {
        boolean[] allowed = {true};
        try (SnapshotScope scope = SnapshotScope.enter(10)) {
            Thread capture = new Thread(() -> allowed[0] = SnapshotScope.matches(10));
            capture.start();
            capture.join();
            assertFalse(allowed[0]);
            assertTrue(SnapshotScope.matches(10));
        }
    }
}
