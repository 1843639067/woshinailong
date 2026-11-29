package com.whoiswei.bushinailong.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SnapshotPublicationTest {
    @Test public void disabledRulesArePublishedAsExplicitZeroes() {
        Map<String, Map<String, Integer>> sent = new LinkedHashMap<>();
        assertTrue(SnapshotPublication.publish(Map.of("pkg.a", 63, "pkg.b", 0), (group, value) -> {
            sent.put(group, value); return true;
        }));
        assertEquals(2, sent.size());
        assertEquals(Integer.valueOf(0), sent.get(RuleSnapshot.fileName("pkg.b")).get("bits"));
        assertEquals(2, sent.get(RuleSnapshot.fileName("pkg.a")).size());
        assertFalse(sent.containsKey("pkg.a"));
    }

    @Test public void failedAcknowledgementRetriesTheSameCompletePayload() {
        List<Map<String, Integer>> sent = new ArrayList<>();
        Map<String, Integer> saved = Map.of("pkg.a", 7);
        assertFalse(SnapshotPublication.publish(saved, (group, value) -> { sent.add(value); return false; }));
        assertTrue(SnapshotPublication.publish(saved, (group, value) -> { sent.add(value); return true; }));
        assertEquals(2, sent.size());
        assertEquals(sent.get(0), sent.get(1));
        assertEquals(RuleSnapshot.SCHEMA, sent.get(1).get("schema").intValue());
    }

    @Test public void invalidStateDoesNotPartiallyPublish() {
        Map<String, Object> saved = new LinkedHashMap<>();
        saved.put("pkg.a", 1);
        saved.put("pkg.b", 256);
        List<String> calls = new ArrayList<>();
        assertThrows(IllegalArgumentException.class, () -> SnapshotPublication.publish(saved, (group, value) -> {
            calls.add(group); return true;
        }));
        assertTrue(calls.isEmpty());
    }

    @Test public void fullPayloadContainsNoOtherApplicationData() {
        SnapshotPublication.publish(Map.of("pkg.a", 3, "pkg.b", 4), (group, values) -> {
            assertEquals(java.util.Set.of("schema", "bits"), values.keySet());
            assertTrue(RuleSnapshot.read(values).enabled());
            return true;
        });
    }
    @Test public void secureFlagRemovalIsPublishedForOnlyTheSelectedPackage() {
        Map<String, Map<String, Integer>> sent = new LinkedHashMap<>();
        assertTrue(SnapshotPublication.publish(Map.of("pkg.selected", 64, "pkg.other", 4), (group, values) -> {
            sent.put(group, values); return true;
        }));
        assertTrue(RuleSnapshot.read(sent.get(RuleSnapshot.fileName("pkg.selected"))).disableSecure);
        assertFalse(RuleSnapshot.read(sent.get(RuleSnapshot.fileName("pkg.other"))).disableSecure);
        sent.clear();
        assertTrue(SnapshotPublication.publish(Map.of("pkg.selected", 0), (group, values) -> {
            sent.put(group, values); return true;
        }));
        assertFalse(RuleSnapshot.read(sent.get(RuleSnapshot.fileName("pkg.selected"))).disableSecure);
    }
}
