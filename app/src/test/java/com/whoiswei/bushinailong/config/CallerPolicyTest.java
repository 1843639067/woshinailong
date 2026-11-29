package com.whoiswei.bushinailong.config;

import org.junit.Test;
import static org.junit.Assert.*;

public final class CallerPolicyTest {
    @Test public void ownPackageCanReadItsRule() {
        assertTrue(CallerPolicy.canRead(12345, 20000, "app.a", new String[] {"app.a"}));
    }
    @Test public void anotherPackageCannotReadOrForgeAReport() {
        assertFalse(CallerPolicy.canRead(12345, 20000, "app.b", new String[] {"app.a"}));
        assertFalse(CallerPolicy.isPrivileged(12345, 20000));
        assertFalse(CallerPolicy.canRead(12345, 20000, null, null));
    }
    @Test public void systemAndOwnerCanReadSnapshots() {
        assertTrue(CallerPolicy.isPrivileged(1000, 20000));
        assertTrue(CallerPolicy.isPrivileged(20000, 20000));
        assertFalse(CallerPolicy.isPrivileged(0, 20000));
        assertFalse(CallerPolicy.isPrivileged(2000, 20000));
    }
}
