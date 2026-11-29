package com.whoiswei.bushinailong.hook;

import com.whoiswei.bushinailong.config.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SecureFlagPolicyTest {
    @Test public void disabledAndUnselectedWindowsRetainTheirSecurity() {
        assertFalse(SecureFlagPolicy.applies(Rule.NONE, "pkg.a", "pkg.a"));
        assertTrue(SecureFlagPolicy.applies(Rule.fromBits(64), "pkg.a", "pkg.a"));
        assertFalse(SecureFlagPolicy.applies(Rule.fromBits(64), "pkg.a", "pkg.b"));
        assertFalse(SecureFlagPolicy.applies(Rule.fromBits(64), "pkg.a", null));
        assertFalse(SecureFlagPolicy.applies(Rule.fromBits(64), "", ""));
        assertFalse(SecureFlagPolicy.applies(Rule.fromBits(64), "android", "android"));
    }
    @Test public void explicitForeignLayoutOwnershipIsRejected() {
        assertFalse(SecureFlagPolicy.acceptsLayoutOwner("pkg.a", "pkg.b"));
        assertTrue(SecureFlagPolicy.acceptsLayoutOwner("pkg.a", "pkg.a"));
        assertTrue(SecureFlagPolicy.acceptsLayoutOwner("pkg.a", null));
        assertTrue(SecureFlagPolicy.acceptsLayoutOwner("pkg.a", ""));
    }
    @Test public void clearingSecurePreservesEveryOtherFlagIncludingHighBits() {
        for (int flags : new int[] {0, 0x2000, 0x2800, 0x80002008, -1}) {
            int result = SecureFlagPolicy.clear(flags);
            assertEquals(0, result & 0x2000);
            assertEquals(flags & ~0x2000, result);
            assertEquals(result, SecureFlagPolicy.clear(result));
        }
    }
}
