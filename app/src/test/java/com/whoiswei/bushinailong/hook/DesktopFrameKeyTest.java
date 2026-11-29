package com.whoiswei.bushinailong.hook;

import org.junit.Test;
import static org.junit.Assert.*;

public final class DesktopFrameKeyTest {
    private final DesktopFrameKey saved = new DesktopFrameKey(1080, 2400, 0, 0, 42);

    @Test public void acceptsOnlyTheSameDisplayConfiguration() {
        assertTrue(saved.accepts(new DesktopFrameKey(1080, 2400, 0, 0, 42)));
        assertFalse(saved.accepts(null));
        assertFalse(saved.accepts(new DesktopFrameKey(1080, 2400, 0, 10, 42)));
        assertFalse(saved.accepts(new DesktopFrameKey(1080, 2400, 0, 0, 43)));
    }

    @Test public void rotationIncludingHalfTurnRequiresANewDesktop() {
        assertFalse(saved.accepts(new DesktopFrameKey(2400, 1080, 1, 0, 42)));
        assertFalse(saved.accepts(new DesktopFrameKey(1080, 2400, 2, 0, 42)));
        assertFalse(saved.accepts(new DesktopFrameKey(720, 1600, 0, 0, 42)));
    }

    @Test public void rejectsUnknownOrOversizedSourcesBeforeAllocatingBuffers() {
        assertFalse(new DesktopFrameKey(0, 2400, 0, 0, 42).valid());
        assertFalse(new DesktopFrameKey(1080, 2400, 0, 0, -1).valid());
        assertFalse(new DesktopFrameKey(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 0, 42).valid());
        assertFalse(new DesktopFrameKey(1080, 2400, 4, 0, 42).valid());
        assertFalse(new DesktopFrameKey(1080, 2400, 0, -1, 42).valid());
    }
}
