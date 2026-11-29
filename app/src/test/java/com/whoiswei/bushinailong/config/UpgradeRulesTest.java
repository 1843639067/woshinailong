package com.whoiswei.bushinailong.config;

import java.util.Properties;
import org.junit.Test;
import static org.junit.Assert.*;

public final class UpgradeRulesTest {
    private Properties valid() {
        Properties data = new Properties();
        data.setProperty("format", "1"); data.setProperty("package", "com.whoiswei.bushinailong");
        data.setProperty("source", "5"); data.setProperty("target", "6"); data.setProperty("count", "2");
        data.setProperty("rule.pkg.enabled", "63"); data.setProperty("rule.pkg.disabled", "0");
        return data;
    }
    @Test public void preservesEnabledAndExplicitlyDisabledRules() {
        var rules = UpgradeRules.decode(valid(), "com.whoiswei.bushinailong", 6);
        assertEquals(Integer.valueOf(63), rules.get("pkg.enabled"));
        assertEquals(Integer.valueOf(0), rules.get("pkg.disabled"));
    }
    @Test public void rejectsBackupForAnotherApplicationOrVersion() {
        assertThrows(IllegalArgumentException.class, () -> UpgradeRules.decode(valid(), "another.app", 6));
        assertThrows(IllegalArgumentException.class, () -> UpgradeRules.decode(valid(), "com.whoiswei.bushinailong", 7));
        Properties data = valid(); data.setProperty("source", "6");
        assertThrows(IllegalArgumentException.class, () -> UpgradeRules.decode(data, "com.whoiswei.bushinailong", 6));
    }
    @Test public void rejectsTruncatedAndInvalidBackupsBeforeImport() {
        Properties data = valid(); data.remove("rule.pkg.enabled");
        assertThrows(IllegalArgumentException.class, () -> UpgradeRules.decode(data, "com.whoiswei.bushinailong", 6));
        data.setProperty("rule.pkg.enabled", "64");
        assertThrows(IllegalArgumentException.class, () -> UpgradeRules.decode(data, "com.whoiswei.bushinailong", 6));
    }
}
