package com.whoiswei.bushinailong.hook;

import java.util.concurrent.FutureTask;
import org.junit.Test;
import static org.junit.Assert.*;

public class FocusDispatchScopeTest {
    private static final FocusDispatchScope.Kind WINDOW = FocusDispatchScope.Kind.WINDOW;

    @Test public void frameworkSuperclassReceivesActualLoss() {
        Object receiver = new Object();
        try (FocusDispatchScope scope = FocusDispatchScope.enter(receiver, WINDOW, false)) {
            assertFalse(FocusDispatchScope.actual(receiver, WINDOW, true));
        }
        assertTrue(FocusDispatchScope.actual(receiver, WINDOW, true));
    }

    @Test public void superclassChainKeepsOriginalValueAcrossAppOverrides() {
        Object receiver = new Object();
        try (FocusDispatchScope outer = FocusDispatchScope.enter(receiver, WINDOW, false);
             FocusDispatchScope inner = FocusDispatchScope.enter(receiver, WINDOW,
                     FocusDispatchScope.actual(receiver, WINDOW, true))) {
            assertFalse(FocusDispatchScope.actual(receiver, WINDOW, true));
        }
    }

    @Test public void anotherWindowDoesNotInheritTheFirstWindowsLoss() {
        Object first = new Object();
        Object second = new Object();
        try (FocusDispatchScope outer = FocusDispatchScope.enter(first, WINDOW, false)) {
            assertTrue(FocusDispatchScope.actual(second, WINDOW, true));
            try (FocusDispatchScope inner = FocusDispatchScope.enter(second, WINDOW, true)) {
                assertFalse(FocusDispatchScope.actual(first, WINDOW, true));
                assertTrue(FocusDispatchScope.actual(second, WINDOW, false));
            }
            assertFalse(FocusDispatchScope.actual(first, WINDOW, true));
        }
    }

    @Test public void topResumedAndWindowEventsRemainIndependent() {
        Object receiver = new Object();
        try (FocusDispatchScope scope = FocusDispatchScope.enter(receiver, WINDOW, false)) {
            assertTrue(FocusDispatchScope.actual(receiver, FocusDispatchScope.Kind.TOP_RESUMED, true));
        }
    }

    @Test public void thrownApplicationCallbackDoesNotLeaveStaleScope() {
        Object receiver = new Object();
        try {
            try (FocusDispatchScope scope = FocusDispatchScope.enter(receiver, WINDOW, false)) {
                throw new IllegalArgumentException("Fixture");
            }
        } catch (IllegalArgumentException expected) {
            assertTrue(FocusDispatchScope.actual(receiver, WINDOW, true));
        }
    }

    @Test public void eventScopeDoesNotLeakIntoAnImeWorkerThread() throws Exception {
        Object receiver = new Object();
        try (FocusDispatchScope scope = FocusDispatchScope.enter(receiver, WINDOW, false)) {
            FutureTask<Boolean> worker = new FutureTask<>(() -> FocusDispatchScope.actual(receiver, WINDOW, true));
            Thread thread = new Thread(worker, "focus-scope-test");
            thread.start();
            assertTrue(worker.get());
            thread.join();
            assertFalse(FocusDispatchScope.actual(receiver, WINDOW, true));
        }
    }
}
