package com.whoiswei.bushinailong.hook;

import org.junit.Test;
import static org.junit.Assert.*;

public final class LayerMarkTest {
    @Test public void replacementInsideSameWrapperMustBeProtectedAgain() {
        LayerMark mark = new LayerMark();
        assertTrue(mark.needsApply(41, true));
        mark.committed(true);
        assertFalse(mark.needsApply(41, true));
        // ViewRootImpl reuses mSurfaceControl, but its native layer is now 42.
        assertTrue(mark.needsApply(42, true));
        mark.committed(true);
        assertFalse(mark.needsApply(42, true));
    }

    @Test public void toggleOffClearsOnlyPreviouslyAppliedFlag() {
        LayerMark mark = new LayerMark();
        assertFalse(mark.needsApply(7, false));
        assertTrue(mark.needsApply(7, true));
        mark.committed(true);
        assertTrue(mark.needsApply(7, false));
        mark.committed(false);
        assertFalse(mark.needsApply(7, false));
    }

    @Test public void failedEnableOrDisableIsRetried() {
        LayerMark mark = new LayerMark();
        assertTrue(mark.needsApply(8, true));
        assertTrue(mark.needsApply(8, true)); // Transaction failed; no committed call.
        mark.committed(true);
        assertTrue(mark.needsApply(8, false));
        assertTrue(mark.needsApply(8, false));
    }

    @Test public void unknownNativeIdentityNeverSuppressesProtection() {
        LayerMark mark = new LayerMark();
        assertTrue(mark.needsApply(-1, true));
        mark.committed(true);
        assertTrue(mark.needsApply(-1, true));
        assertTrue(mark.needsApply(-1, false));
        mark.committed(false);
        assertFalse(mark.needsApply(-1, false));
    }

    @Test public void destroyedLayerDoesNotCarryItsAppliedStateToNewLayer() {
        LayerMark mark = new LayerMark();
        assertTrue(mark.needsApply(1, true));
        mark.committed(true);
        mark.needsApply(-1, false);
        assertTrue(mark.needsApply(2, true));
        assertFalse(mark.needsApply(3, false));
    }
}
