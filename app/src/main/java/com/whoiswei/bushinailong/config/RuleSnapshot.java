package com.whoiswei.bushinailong.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;

/** A snapshot contains one app's non-secret rule bits, never the full app list. */
public final class RuleSnapshot {
    public static final int SCHEMA = 1;
    private RuleSnapshot() {}

    public static String fileName(String pkg) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(pkg.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder("rule_");
            for (byte value : digest) {
                name.append(Character.forDigit((value >>> 4) & 15, 16));
                name.append(Character.forDigit(value & 15, 16));
            }
            return name.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static Rule read(Map<String, ?> values) {
        // Missing/unreadable files must not masquerade as successfully loaded NONE rules.
        if (!Integer.valueOf(SCHEMA).equals(values.get("schema"))
                || !(values.get("bits") instanceof Integer bits)
                || bits < 0 || bits > Rule.ALL_BITS) {
            throw new IllegalStateException("Missing or invalid per-app rule snapshot");
        }
        return Rule.fromBits(bits);
    }
}
