package com.whoiswei.bushinailong.config;

import java.util.LinkedHashMap;
import java.util.Map;

/** The transport receives complete, per-application snapshots even when retrying an unchanged value. */
public final class SnapshotPublication {
    @FunctionalInterface public interface Store {
        boolean replace(String group, Map<String, Integer> values);
    }
    private SnapshotPublication() {}

    public static boolean publish(Map<String, ?> saved, Store store) {
        Map<String, Map<String, Integer>> snapshots = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : saved.entrySet()) {
            if (!(entry.getValue() instanceof Integer bits) || bits < 0 || bits > Rule.ALL_BITS) {
                throw new IllegalArgumentException("Invalid persisted rule");
            }
            snapshots.put(RuleSnapshot.fileName(entry.getKey()), Map.of("schema", RuleSnapshot.SCHEMA, "bits", bits));
        }
        for (Map.Entry<String, Map<String, Integer>> entry : snapshots.entrySet()) {
            if (!store.replace(entry.getKey(), entry.getValue())) return false;
        }
        return true;
    }
}
