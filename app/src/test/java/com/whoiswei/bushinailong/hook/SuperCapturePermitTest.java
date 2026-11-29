package com.whoiswei.bushinailong.hook;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SuperCapturePermitTest {
    @Test public void onlyTheExactArgumentsOnTheSameThreadAreAllowed() throws Exception {
        Object args = new Object(), other = new Object();
        assertFalse(SuperCapturePermit.allows(args));
        try (SuperCapturePermit ignored = SuperCapturePermit.enter(args)) {
            assertTrue(SuperCapturePermit.allows(args)); assertFalse(SuperCapturePermit.allows(other));
            AtomicBoolean leaked = new AtomicBoolean();
            Thread reader = new Thread(() -> leaked.set(SuperCapturePermit.allows(args))); reader.start(); reader.join();
            assertFalse(leaked.get());
        }
        assertFalse(SuperCapturePermit.allows(args));
    }
    @Test public void nestedPermitsRestoreTheirPredecessorEvenAfterFailure() {
        Object first = new Object(), second = new Object();
        try (SuperCapturePermit outer = SuperCapturePermit.enter(first)) {
            try (SuperCapturePermit inner = SuperCapturePermit.enter(second)) {
                assertFalse(SuperCapturePermit.allows(first)); assertTrue(SuperCapturePermit.allows(second));
                throw new IllegalStateException("capture failed");
            } catch (IllegalStateException expected) { assertTrue(SuperCapturePermit.allows(first)); }
        }
        assertFalse(SuperCapturePermit.allows(first));
        assertThrows(IllegalArgumentException.class, () -> SuperCapturePermit.enter(null));
    }
}
