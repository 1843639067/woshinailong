package com.whoiswei.bushinailong.capture;

import org.junit.Test;
import static org.junit.Assert.*;

public final class PublicationReceiptTest {
    @Test public void returningFromAVoidWriteDoesNotConfirmAnything() {
        PublicationReceipt receipt = new PublicationReceipt();
        assertTrue(receipt.arm());
        assertEquals(PublicationReceipt.UNKNOWN, receipt.outcome());
    }
    @Test public void onlyAnArmedMatchingMutationCanConfirmTheImage() {
        PublicationReceipt receipt = new PublicationReceipt();
        receipt.observe(true); assertEquals(PublicationReceipt.UNKNOWN, receipt.outcome());
        assertTrue(receipt.arm()); receipt.observe(false);
        assertEquals(PublicationReceipt.UNKNOWN, receipt.outcome());
        receipt.observe(true); assertEquals(PublicationReceipt.COPIED, receipt.outcome());
        assertFalse(receipt.canWrite());
    }
    @Test public void revokedAuthorizationCannotBePromotedToCopied() {
        PublicationReceipt receipt = new PublicationReceipt();
        receipt.arm(); receipt.reject(); receipt.observe(true);
        assertEquals(PublicationReceipt.REJECTED, receipt.outcome()); assertFalse(receipt.canWrite());
    }
    @Test public void closedAuthorityCannotAuthorizeALateWrite() {
        PublicationReceipt receipt = new PublicationReceipt();
        receipt.arm(); receipt.close(); receipt.observe(true);
        assertFalse(receipt.canWrite()); assertEquals(PublicationReceipt.UNKNOWN, receipt.outcome());
        assertFalse(receipt.arm());
    }
    @Test public void anObservedCopyRemainsAFactAfterCleanupOrASecondFailure() {
        PublicationReceipt receipt = new PublicationReceipt();
        receipt.arm(); receipt.observe(true); receipt.reject(); receipt.close();
        assertEquals(PublicationReceipt.COPIED, receipt.outcome()); assertFalse(receipt.arm());
    }
    @Test public void twoCapturesCannotShareAnOldSuccessfulReceipt() {
        PublicationReceipt first = new PublicationReceipt(), second = new PublicationReceipt();
        first.arm(); first.observe(true); second.arm();
        assertEquals(PublicationReceipt.COPIED, first.outcome());
        assertEquals(PublicationReceipt.UNKNOWN, second.outcome()); assertFalse(second.arm());
    }
}
