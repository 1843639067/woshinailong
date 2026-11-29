package com.whoiswei.bushinailong.config;

import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public final class RuleSnapshotTest {
    @Test public void missingFileIsNotASuccessfulDisabledRule() {
        assertThrows(IllegalStateException.class, () -> RuleSnapshot.read(Map.of()));
    }

    @Test public void explicitDisableClearsAllFeatures() {
        Rule rule = RuleSnapshot.read(Map.of("schema", 1, "bits", 0));
        assertFalse(rule.enabled());
        assertEquals(0, rule.bits());
    }

    @Test public void rejectsUnknownSchemaAndMalformedBits() {
        assertThrows(IllegalStateException.class,
                () -> RuleSnapshot.read(Map.of("schema", 2, "bits", 63)));
        assertThrows(IllegalStateException.class,
                () -> RuleSnapshot.read(Map.of("schema", 1, "bits", "63")));
        assertThrows(IllegalStateException.class,
                () -> RuleSnapshot.read(Map.of("schema", 1, "bits", 256)));
    }

    @Test public void allConfiguredFeaturesSurviveSnapshot() {
        assertEquals(63, RuleSnapshot.read(Map.of("schema", 1, "bits", 63)).bits());
        assertEquals(127, RuleSnapshot.read(Map.of("schema", 1, "bits", 127)).bits());
        assertTrue(RuleSnapshot.read(Map.of("schema", 1, "bits", 64)).disableSecure);
        assertTrue(RuleSnapshot.read(Map.of("schema", 1, "bits", 128)).superCapture);
    }

    @Test public void packageNamesCannotEscapeSnapshotDirectory() {
        assertTrue(RuleSnapshot.fileName("../../rules").matches("rule_[a-f0-9]{64}"));
        assertNotEquals(RuleSnapshot.fileName("com.example.alpha"),
                RuleSnapshot.fileName("com.example.beta"));
    }
}
