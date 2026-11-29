package com.whoiswei.bushinailong.config;

import org.junit.Test;
import static org.junit.Assert.*;

public final class RuleSourcePolicyTest {
    @Test public void staleDisabledSnapshotCannotOverrideAnEnabledProviderRule() {
        assertEquals(4, RuleSourcePolicy.select(Rule.fromBits(4), Rule.NONE, Rule.NONE, false).bits());
    }

    @Test public void staleEnabledSnapshotCannotUndoAProviderDisable() {
        assertEquals(0, RuleSourcePolicy.select(Rule.NONE, Rule.fromBits(4), Rule.fromBits(4), true).bits());
    }

    @Test public void transientProviderFailureDoesNotRollBackToAStaleSnapshot() {
        assertEquals(4, RuleSourcePolicy.select(null, Rule.NONE, Rule.fromBits(4), true).bits());
    }
    @Test public void providerFailureCannotDiscardANewlyEnabledSnapshotGuard() {
        assertEquals(4, RuleSourcePolicy.select(null, Rule.fromBits(4), Rule.NONE, true).bits());
        assertEquals(7, RuleSourcePolicy.select(null, Rule.fromBits(4), Rule.fromBits(3), true).bits());
    }

    @Test public void snapshotSupportsEarlyLoadingBeforeAContextExists() {
        assertEquals(4, RuleSourcePolicy.select(null, Rule.fromBits(4), null, false).bits());
        assertNull(RuleSourcePolicy.select(null, null, null, false));
    }
    @Test public void providerDecidesWhetherToRemoveSecureFlags() {
        assertTrue(RuleSourcePolicy.select(Rule.fromBits(64), Rule.NONE, Rule.NONE, true).disableSecure);
        assertFalse(RuleSourcePolicy.select(Rule.NONE, Rule.fromBits(64), Rule.fromBits(64), true).disableSecure);
        assertTrue(RuleSourcePolicy.select(null, Rule.fromBits(64), null, false).disableSecure);
    }
    @Test public void staleSnapshotsCannotEnableSecurityRelaxationAfterProviderWasRead() {
        assertFalse(RuleSourcePolicy.select(null, Rule.fromBits(64), Rule.NONE, true).disableSecure);
        assertFalse(RuleSourcePolicy.select(null, Rule.NONE, Rule.fromBits(64), true).disableSecure);
        assertFalse(RuleSourcePolicy.select(null, null, Rule.fromBits(68), true).disableSecure);
        assertTrue(RuleSourcePolicy.select(null, null, Rule.fromBits(68), true).hideCapture);
        assertTrue(RuleSourcePolicy.select(null, Rule.fromBits(64), Rule.fromBits(64), true).disableSecure);
    }
    @Test public void staleOrMissingSnapshotsCannotEnableOrRetainSuperCapture() {
        assertFalse(RuleSourcePolicy.select(null, Rule.fromBits(128), Rule.NONE, true).superCapture);
        assertFalse(RuleSourcePolicy.select(null, Rule.NONE, Rule.fromBits(128), true).superCapture);
        assertFalse(RuleSourcePolicy.select(null, null, Rule.fromBits(132), true).superCapture);
        assertTrue(RuleSourcePolicy.select(null, null, Rule.fromBits(132), true).hideCapture);
        assertTrue(RuleSourcePolicy.select(Rule.fromBits(128), Rule.NONE, Rule.NONE, true).superCapture);
    }
}
