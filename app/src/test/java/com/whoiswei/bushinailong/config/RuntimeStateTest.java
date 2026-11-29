package com.whoiswei.bushinailong.config;

import org.junit.Test;
import static org.junit.Assert.*;

public final class RuntimeStateTest {
    @Test public void previewCompatibilityFailureCanBeReportedWithoutClaimingLayerFailure() {
        assertEquals(RuntimeState.PREVIEW_UNAVAILABLE, RuntimeState.sanitize(8));
        assertNotEquals(RuntimeState.LAYER_FAILED, RuntimeState.PREVIEW_UNAVAILABLE);
    }

    @Test public void outOfRangeReportsCannotIntroduceNewStateCodes() {
        assertEquals(0, RuntimeState.sanitize(-1));
        assertEquals(0, RuntimeState.sanitize(10));
        assertEquals(0, RuntimeState.sanitize(Integer.MAX_VALUE));
    }

    @Test public void focusCompatibilityFailureHasItsOwnCapabilityCode() {
        assertEquals(RuntimeState.FOCUS_UNAVAILABLE, RuntimeState.sanitize(9));
        assertNotEquals(RuntimeState.LAYER_FAILED, RuntimeState.FOCUS_UNAVAILABLE);
    }
}
