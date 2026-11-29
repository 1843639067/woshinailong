package com.whoiswei.bushinailong.config;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/** Validates a backup written by the same-signer instrumentation before replacing a legacy module. */
public final class UpgradeRules {
    private UpgradeRules() {}
    public static Map<String, Integer> decode(Properties data, String owner, int target) {
        if (!"1".equals(data.getProperty("format")) || !owner.equals(data.getProperty("package"))
                || Integer.parseInt(data.getProperty("target")) != target) {
            throw new IllegalArgumentException("Wrong upgrade backup identity");
        }
        int source = Integer.parseInt(data.getProperty("source"));
        int count = Integer.parseInt(data.getProperty("count"));
        if (source < 1 || source >= target || count < 0 || count > 10000) {
            throw new IllegalArgumentException("Invalid upgrade version or rule count");
        }
        Map<String, Integer> rules = new LinkedHashMap<>();
        for (String key : data.stringPropertyNames()) {
            if (!key.startsWith("rule.")) continue;
            String pkg = key.substring(5);
            int bits = Integer.parseInt(data.getProperty(key));
            if (pkg.isEmpty() || bits < 0 || bits > 63) throw new IllegalArgumentException("Invalid upgrade rule");
            rules.put(pkg, bits);
        }
        if (rules.size() != count) throw new IllegalArgumentException("Incomplete upgrade backup");
        return rules;
    }
}
