package com.whoiswei.bushinailong.capture;

import com.whoiswei.bushinailong.config.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SuperCapturePolicyTest {
    @Test public void onlySelectedPrimaryUserPackagesAreEligible() {
        assertFalse(SuperCapturePolicy.selected(Rule.NONE, "pkg.a", 10001));
        assertTrue(SuperCapturePolicy.selected(Rule.fromBits(128), "pkg.a", 10001));
        assertTrue(SuperCapturePolicy.selected(Rule.fromBits(128), "com.android.settings", 1000));
        assertFalse(SuperCapturePolicy.selected(Rule.fromBits(128), "android", 1000));
        assertFalse(SuperCapturePolicy.selected(Rule.fromBits(128), "pkg.a", 110001));
        assertFalse(SuperCapturePolicy.selected(Rule.fromBits(128), null, 10001));
        assertFalse(SuperCapturePolicy.selected(Rule.fromBits(128), "pkg.a", -1));
    }
    @Test public void invalidCaptureDimensionsAndStatusAreBounded() {
        assertTrue(SuperCaptureStatus.supportedSize(1440,3200));
        assertFalse(SuperCaptureStatus.supportedSize(0,3200)); assertFalse(SuperCaptureStatus.supportedSize(-1,3200));
        assertFalse(SuperCaptureStatus.supportedSize(Integer.MAX_VALUE,Integer.MAX_VALUE));
        assertEquals(SuperCaptureStatus.FAILED, SuperCaptureStatus.sanitize(99));
        assertEquals(SuperCaptureStatus.UNCONFIRMED, SuperCaptureStatus.sanitize(SuperCaptureStatus.UNCONFIRMED));
    }
}
