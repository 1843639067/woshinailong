package com.whoiswei.bushinailong.hook;

import java.util.concurrent.atomic.AtomicReference;
import java.util.ArrayList;
import java.util.List;
import com.whoiswei.bushinailong.config.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ScreenshotBroadcastsTest {
    @Test public void droppedBroadcastStillFinishesWithoutCallingTheReceiver() {
        int[] calls = new int[2];
        ScreenshotBroadcasts.guarded(() -> calls[0]++, () -> Rule.fromBits(4), () -> true,
                () -> calls[1]++).run();
        assertArrayEquals(new int[] {0, 1}, calls);
    }

    @Test public void unrelatedBroadcastRetainsItsNormalFrameworkCompletion() {
        int[] calls = new int[2];
        ScreenshotBroadcasts.guarded(() -> calls[0]++, () -> Rule.fromBits(4), () -> false,
                () -> calls[1]++).run();
        assertArrayEquals(new int[] {1, 0}, calls);
    }

    @Test public void evaluatesTheRuleWhenQueuedBroadcastActuallyRuns() {
        AtomicReference<Rule> rule = new AtomicReference<>(Rule.NONE);
        int[] calls = new int[2];
        Runnable queued = ScreenshotBroadcasts.guarded(() -> calls[0]++, rule::get, () -> true,
                () -> calls[1]++);
        rule.set(Rule.fromBits(4));
        queued.run();
        rule.set(Rule.NONE);
        queued.run();
        assertArrayEquals(new int[] {1, 1}, calls);
    }

    @Test public void disabledRuleDoesNotInspectThePayload() {
        boolean[] delivered = {false};
        ScreenshotBroadcasts.guarded(() -> delivered[0] = true, () -> Rule.NONE,
                () -> { throw new AssertionError("Disabled gate inspected a broadcast"); },
                () -> { throw new AssertionError("Disabled gate finished a broadcast"); }).run();
        assertTrue(delivered[0]);
    }

    @Test public void completionFailureNeverDeliversTheBlockedScreenshot() {
        boolean[] delivered = {false};
        assertThrows(IllegalStateException.class, () -> ScreenshotBroadcasts.guarded(
                () -> delivered[0] = true, () -> Rule.fromBits(4), () -> true,
                () -> { throw new IllegalStateException("completion unavailable"); }).run());
        assertFalse(delivered[0]);
    }
    @Test public void localQueueRetainsNonScreenshotEventsAndTheirOrder() {
        List<String> queue = new ArrayList<>(List.of("order_changed", "ScreenshotComplete",
                "action_orderdetail_screenshot", "payment_state", "com.taobao.pink.feedback.action.screenshot"));
        ScreenshotBroadcasts.dropBlocked(queue, ScreenshotEvents::isNotification);
        assertEquals(List.of("order_changed", "payment_state"), queue);
    }
}
