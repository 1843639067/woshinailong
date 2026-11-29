package com.whoiswei.bushinailong.capture;

import org.junit.Test;
import static org.junit.Assert.*;

public final class VolumeChangeSequenceTest {
    private final VolumeChangeSequence sequence = new VolumeChangeSequence();
    private boolean event(String owner, int stream, int before, int after, long time) {
        return sequence.change(owner, stream, before, after, time);
    }
    private boolean event(int before, int after, long time) { return event("pkg.selected", 3, before, after, time); }
    @Test public void fourActualChangesTriggerAtTheSecondDecrease() {
        assertFalse(event(5,6,0)); assertFalse(event(6,7,200)); assertFalse(event(7,6,400));
        assertTrue(event(6,5,600));
    }
    @Test public void noForegroundOrDisabledSelectionClearsTheGesture() {
        event(5,6,0); event(6,7,200);
        assertFalse(event(null,3,7,6,400)); assertFalse(event(6,5,600));
    }
    @Test public void movingToAnotherRealForegroundCannotReuseTheOldPrefix() {
        event("pkg.a",3,5,6,0); event("pkg.a",3,6,7,200);
        assertFalse(event("pkg.b",3,7,6,400)); assertFalse(event("pkg.a",3,6,5,600));
    }
    @Test public void differentStreamsCannotCompleteEachOthersSequence() {
        event("pkg.selected",3,5,6,0); event("pkg.selected",3,6,7,200);
        assertFalse(event("pkg.selected",2,7,6,400)); assertFalse(event("pkg.selected",2,6,5,600));
        assertFalse(event(7,6,700)); assertTrue(event(6,5,800));
    }
    @Test public void aliasesAreClearedAfterOneStreamCompletes() {
        event("pkg.selected",3,5,6,0); event("pkg.selected",2,5,6,1);
        event("pkg.selected",3,6,7,200); event("pkg.selected",2,6,7,201);
        event("pkg.selected",3,7,6,400); event("pkg.selected",2,7,6,401);
        assertTrue(event("pkg.selected",3,6,5,600));
        assertFalse(event("pkg.selected",2,6,5,601));
    }
    @Test public void duplicateNotificationsAreNotAdditionalChanges() {
        assertFalse(event(5,6,0)); assertFalse(event(5,6,1));
        assertFalse(event(6,5,200)); assertFalse(event(5,4,400));
    }
    @Test public void reachingALimitWithoutAChangeIsNotAnAdditionalIncrease() {
        event(14,15,0); assertFalse(event(15,15,200));
        assertFalse(event(15,14,400)); assertFalse(event(14,13,600));
    }
    @Test public void missingAVolumeTransitionResetsThePrefix() {
        event(5,6,0); assertFalse(event(8,9,200));
        assertFalse(event(9,8,400)); assertFalse(event(8,7,600));
    }
    @Test public void longGapsAndBackwardsTimesCannotComplete() {
        event(5,6,0); event(6,7,200);
        assertFalse(event(7,6,1201)); assertFalse(event(6,5,1401));
        sequence.reset(); event(5,6,300); event(6,7,500);
        assertFalse(event(7,6,100)); assertFalse(event(6,5,600));
    }
    @Test public void invalidStreamLevelAndTimeClearPendingChanges() {
        event(5,6,0); event(6,7,200);
        assertFalse(event("pkg.selected",-1,7,6,400)); assertFalse(event(6,5,600));
        sequence.reset(); assertFalse(event("pkg.selected",3,-1,6,0));
        assertFalse(event("pkg.selected",32,5,6,0)); assertFalse(event(5,6,-1));
    }
    @Test public void extraIncreasesKeepAnOverlappingPrefix() {
        event(5,6,0); event(6,7,200); event(7,8,400);
        assertFalse(event(8,7,600)); assertTrue(event(7,6,800));
    }
    @Test public void anAbandonedDecreaseStartsANewSequence() {
        event(5,6,0); event(6,7,200); event(7,6,400);
        event(6,7,600); event(7,8,800);
        assertFalse(event(8,7,1000)); assertTrue(event(7,6,1200));
    }
    @Test public void eachChangeCountsOnceRegardlessOfItsMagnitude() {
        event(0,10,0); event(10,15,200); event(15,5,400);
        assertTrue(event(5,0,600));
    }
    @Test public void aNewCompleteGestureCanFollowTheFirstOne() {
        event(5,6,0); event(6,7,200); event(7,6,400); assertTrue(event(6,5,600));
        event(5,6,1500); event(6,7,1700); event(7,6,1900); assertTrue(event(6,5,2100));
    }
    @Test public void switchingOutputDeviceCannotCompleteTheOldSequence() {
        sequence.change("pkg.selected",3,2,5,6,0); sequence.change("pkg.selected",3,2,6,7,200);
        assertFalse(sequence.change("pkg.selected",3,128,7,6,400));
        assertFalse(sequence.change("pkg.selected",3,128,6,5,600));
    }
    @Test public void aFreshSequenceOnAnotherOutputDeviceWorks() {
        sequence.change("pkg.selected",3,2,5,6,0); sequence.change("pkg.selected",3,2,6,7,200);
        sequence.change("pkg.selected",3,128,5,6,400); sequence.change("pkg.selected",3,128,6,7,600);
        assertFalse(sequence.change("pkg.selected",3,128,7,6,800));
        assertTrue(sequence.change("pkg.selected",3,128,6,5,1000));
    }
}
