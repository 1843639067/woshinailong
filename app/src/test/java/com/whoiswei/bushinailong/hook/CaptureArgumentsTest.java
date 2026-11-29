package com.whoiswei.bushinailong.hook;

import org.junit.Test;
import static org.junit.Assert.*;

public final class CaptureArgumentsTest {
    private static final class LegacyArgs {
        private final long[] mNativeExcludeLayers;
        LegacyArgs(long[] original) { mNativeExcludeLayers = original; }
    }

    @Test public void preserveSystemExclusionsWithoutMutatingTheirArray() {
        long[] original = {10, 20};
        long[] added = {30, 40};
        long[] result = CaptureArguments.append(original, added);
        assertArrayEquals(new long[] {10, 20, 30, 40}, result);
        result[0] = 99;
        assertArrayEquals(new long[] {10, 20}, original);
        assertArrayEquals(new long[] {30, 40}, added);
    }

    @Test public void absentSystemExclusionsStillExcludeProtectedWindows() {
        assertArrayEquals(new long[] {5, 6}, CaptureArguments.append(null, new long[] {5, 6}));
    }

    @Test public void disablingPrivacyLeavesOnlySystemExclusions() {
        assertArrayEquals(new long[] {2}, CaptureArguments.append(new long[] {2}, new long[0]));
        assertArrayEquals(new long[0], CaptureArguments.append(null, new long[0]));
    }

    @Test public void restoreLegacyArgumentsWhenNativeCaptureThrows() throws Exception {
        long[] original = {7};
        LegacyArgs args = new LegacyArgs(original);
        try {
            try (CaptureArguments ignored = new CaptureArguments(args, new long[] {8})) {
                assertArrayEquals(new long[] {7, 8}, args.mNativeExcludeLayers);
                throw new IllegalStateException("simulated native capture failure");
            }
        } catch (IllegalStateException expected) {
            assertEquals("simulated native capture failure", expected.getMessage());
        }
        assertSame(original, args.mNativeExcludeLayers);
    }

    @Test public void reusedLegacyArgsDoNotRetainPreviousProtectedWindow() throws Exception {
        LegacyArgs args = new LegacyArgs(null);
        try (CaptureArguments ignored = new CaptureArguments(args, new long[] {1})) {
            assertArrayEquals(new long[] {1}, args.mNativeExcludeLayers);
        }
        assertNull(args.mNativeExcludeLayers);
        try (CaptureArguments ignored = new CaptureArguments(args, new long[] {2})) {
            assertArrayEquals(new long[] {2}, args.mNativeExcludeLayers);
        }
        assertNull(args.mNativeExcludeLayers);
    }

    @Test public void nestedLegacyCapturesRestoreEachCallingContext() throws Exception {
        long[] original = {1};
        LegacyArgs args = new LegacyArgs(original);
        try (CaptureArguments outer = new CaptureArguments(args, new long[] {2})) {
            try (CaptureArguments inner = new CaptureArguments(args, new long[] {3})) {
                assertArrayEquals(new long[] {1, 2, 3}, args.mNativeExcludeLayers);
            }
            assertArrayEquals(new long[] {1, 2}, args.mNativeExcludeLayers);
        }
        assertSame(original, args.mNativeExcludeLayers);
    }
}
