package com.whoiswei.bushinailong.capture;

import org.junit.Test;
import static org.junit.Assert.*;

public final class VolumeSequenceTest {
    private final VolumeSequence sequence = new VolumeSequence();
    private boolean press(int key, long time) { return press(key, time, 4); }
    private boolean press(int key, long time, int device) {
        assertFalse(sequence.event(key, 0, 0, false, time, device));
        return sequence.event(key, 1, 0, false, time + 50, device);
    }
    @Test public void triggersOnlyAfterTheFourthReleasedPress() {
        assertFalse(press(24, 0)); assertFalse(press(24, 200)); assertFalse(press(25, 400));
        assertFalse(sequence.event(25, 0, 0, false, 600, 4));
        assertTrue(sequence.event(25, 1, 0, false, 650, 4));
        assertFalse(sequence.event(25, 1, 0, false, 650, 4));
    }
    @Test public void supportsOverlappingUpPrefixes() {
        assertFalse(press(24, 0)); assertFalse(press(24, 200)); assertFalse(press(24, 400));
        assertFalse(press(25, 600)); assertTrue(press(25, 800));
    }
    @Test public void wrongOrderAndChordsCannotTrigger() {
        int index = 0;
        for (int key : new int[]{25,25,24,25,24,25}) assertFalse(press(key, 200L * index++));
        sequence.reset();
        assertFalse(sequence.event(24, 0, 0, false, 0, 4));
        assertFalse(sequence.event(25, 0, 0, false, 20, 4));
        assertFalse(sequence.event(24, 1, 0, false, 50, 4));
        assertFalse(sequence.event(25, 1, 0, false, 70, 4));
    }
    @Test public void duplicateUpsAndLongPressesAreNotAdditionalPresses() {
        assertFalse(press(24, 0)); assertFalse(sequence.event(24, 1, 0, false, 60, 4));
        assertFalse(press(24, 200)); assertFalse(press(25, 400));
        sequence.event(25, 0, 0, false, 600, 4);
        assertFalse(sequence.event(25, 1, 0, false, 1300, 4));
    }
    @Test public void repeatsAndCancelledEventsResetTheGesture() {
        press(24, 0); sequence.event(24, 0, 0, false, 200, 4);
        assertFalse(sequence.event(24, 0, 1, false, 300, 4));
        assertFalse(sequence.event(24, 1, 0, false, 350, 4));
        assertFalse(press(25, 500)); assertFalse(press(25, 700));
        press(24, 1000); press(24, 1200); press(25, 1400);
        sequence.event(25, 0, 0, false, 1600, 4);
        assertFalse(sequence.event(25, 1, 0, true, 1650, 4));
    }
    @Test public void timeoutDeviceChangesAndOtherKeysReset() {
        press(24, 0); press(24, 200); assertFalse(press(25, 1301)); assertFalse(press(25, 1501));
        sequence.reset(); press(24, 0, 4); assertFalse(press(24, 200, 5));
        assertFalse(press(25, 400, 5)); assertFalse(press(25, 600, 5));
        sequence.reset(); press(24, 0); press(24, 200);
        sequence.event(3, 0, 0, false, 300, 4);
        assertFalse(press(25, 400)); assertFalse(press(25, 600));
    }
    @Test public void virtualDevicesAndInvalidTimesCannotTrigger() {
        for (int key : new int[]{24,24,25,25}) assertFalse(press(key, 200, -1));
        assertFalse(sequence.event(24, 0, 0, false, -1, 4));
        press(24, 300); assertFalse(sequence.event(24, 0, 0, false, 100, 4));
        assertFalse(press(25, 400)); assertFalse(press(25, 600));
    }
    @Test public void twoConsecutiveCompleteGesturesAreRecognized() {
        for (int round = 0; round < 2; round++) {
            long base = round * 1500L;
            assertFalse(press(24, base)); assertFalse(press(24, base + 200)); assertFalse(press(25, base + 400));
            assertTrue(press(25, base + 600));
        }
    }
    @Test public void phoneWithSeparateHardwareForUpAndDownCompletesGesture() {
        // Split hardware devices: volume up is pmic_resin (4), volume down is gpio-keys (2).
        assertFalse(press(24, 0, 4)); assertFalse(press(24, 200, 4));
        assertFalse(press(25, 400, 2)); assertTrue(press(25, 600, 2));
    }
    @Test public void changingTheDownDeviceMidGestureDoesNotCompleteIt() {
        press(24, 0, 4); press(24, 200, 4); press(25, 400, 2);
        assertFalse(press(25, 600, 8));
    }
    @Test public void aReleaseFromAnotherDeviceCannotCompleteAPress() {
        press(24, 0, 4); press(24, 200, 4);
        assertFalse(sequence.event(25, 0, 0, false, 400, 2));
        assertFalse(sequence.event(25, 1, 0, false, 450, 8));
        assertFalse(press(25, 600, 2));
    }
    @Test public void splitHardwareKeepsRepeatTimeoutAndVirtualInputChecks() {
        press(24, 0, 4); press(24, 200, 4); press(25, 400, 2);
        assertFalse(sequence.event(25, 0, 1, false, 600, 2));
        assertFalse(press(25, 800, 2));
        sequence.reset(); press(24, 0, 4); press(24, 200, 4);
        assertFalse(press(25, 1301, 2)); assertFalse(press(25, 1501, 2));
        sequence.reset(); press(24, 0, 4); press(24, 200, 4);
        assertFalse(press(25, 400, -1)); assertFalse(press(25, 600, -1));
    }
    @Test public void restartingAfterAnAbandonedDownPrefixUsesNewDownHardware() {
        press(24, 0, 4); press(24, 200, 4); press(25, 400, 2);
        assertFalse(press(24, 600, 4)); assertFalse(press(24, 800, 4));
        assertFalse(press(25, 1000, 8)); assertTrue(press(25, 1200, 8));
    }
}
