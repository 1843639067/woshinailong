package com.whoiswei.bushinailong.config;

import org.junit.Test;
import static org.junit.Assert.*;

public final class RuleTest {
    @Test public void everyCombinationRoundTripsAndNormalizesLegacy() {
        for (int bits = 0; bits <= Rule.ALL_BITS; bits++) {
            Rule rule = Rule.fromBits(bits);
            int expected = (bits & 4) == 0 ? bits & ~16 : bits;
            if ((bits & 128) != 0) expected &= ~64;
            assertEquals(expected, rule.bits());
            assertEquals(expected, Rule.fromBits(rule.bits()).bits());
        }
    }
    @Test public void onlyColorDoesNotEnableIsolation() {
        assertFalse(Rule.fromBits(32).enabled());
        assertEquals(0xffffffff, Rule.fromBits(32).color());
        assertEquals(0xff000000, Rule.NONE.color());
    }
    @Test public void featureSwitchesAreIndependent() {
        for (int bit : new int[] {1, 2, 4, 8, 64, 128}) assertTrue(Rule.fromBits(bit).enabled());
        assertTrue(Rule.fromBits(1).privacy);
        assertFalse(Rule.fromBits(1).security);
    }
    @Test public void superCapturePreservesFlagsAndOldRulesDoNotEnableIt() {
        for (int bits = 0; bits < 128; bits++) assertFalse(Rule.fromBits(bits).superCapture);
        assertTrue(Rule.fromBits(128).superCapture);
        assertFalse(Rule.fromBits(128 | 64).disableSecure);
        assertEquals(128, Rule.fromBits(128 | 64).bits());
    }
    @Test public void oldRulesDoNotEnableSecureFlagRemoval() {
        for (int bits = 0; bits < 64; bits++) assertFalse(Rule.fromBits(bits).disableSecure);
        assertFalse(new Rule(true, true, true, true, true, true).disableSecure);
        assertEquals(64, Rule.fromBits(64).bits());
        assertFalse(Rule.fromBits(64).privacy);
        assertFalse(Rule.fromBits(64).security);
    }
}
