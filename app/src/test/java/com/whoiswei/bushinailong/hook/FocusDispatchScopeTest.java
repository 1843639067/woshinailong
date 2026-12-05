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

    @Test public void windowCallbackWrapperPropagatesActualToWrappedActivityAndDialog() {
        Object proxy = new Object();
        Object wrapper = new Object();
        Object activity = new Object();
        FocusDispatchScope.Kind cb = FocusDispatchScope.Kind.WINDOW_CALLBACK;
        try (FocusDispatchScope outer = FocusDispatchScope.enter(proxy, cb, false, true)) {
            // Chained wrapper inherits actual=false from delegating proxy.
            assertFalse(FocusDispatchScope.actual(wrapper, cb, true));
            try (FocusDispatchScope mid = FocusDispatchScope.enter(wrapper, cb,
                    FocusDispatchScope.actual(wrapper, cb, true), true)) {
                // Plain Activity with no override directly hits framework Activity guard.
                assertFalse(FocusDispatchScope.actual(activity, cb, true));
                // AppCompatActivity override inherits actual=false and enters non-delegating scope.
                try (FocusDispatchScope leaf = FocusDispatchScope.enter(activity, cb,
                        FocusDispatchScope.actual(activity, cb, true), false)) {
                    assertFalse(FocusDispatchScope.actual(activity, cb, true));
                    // Unrelated dialog synchronously called inside leaf Activity does NOT inherit wrapper's false.
                    Object unrelatedDialog = new Object();
                    assertTrue(FocusDispatchScope.actual(unrelatedDialog, cb, true));
                }
            }
        }
    }

    @Test public void customViewGroupDirectDispatchPropagatesToDescendantOnly() {
        Object parentGroup = new Object();
        Object childView = new Object();
        Object otherWindowView = new Object();
        try (FocusDispatchScope scope = FocusDispatchScope.enter(parentGroup, WINDOW, false)) {
            assertFalse(FocusDispatchScope.actual(childView, WINDOW, true,
                    (ancestor, candidate) -> ancestor == parentGroup && candidate == childView));
            assertTrue(FocusDispatchScope.actual(otherWindowView, WINDOW, true,
                    (ancestor, candidate) -> ancestor == parentGroup && candidate == childView));
        }
    }

    @Test public void multiWindowPipAndVisibilityScopesRestoreRealFrameworkValues() {
        Object activity = new Object();
        Object view = new Object();
        try (FocusDispatchScope mw = FocusDispatchScope.enter(activity, FocusDispatchScope.Kind.MULTI_WINDOW, true);
             FocusDispatchScope pip = FocusDispatchScope.enter(activity, FocusDispatchScope.Kind.PIP, true);
             FocusDispatchScope vis = FocusDispatchScope.enterInt(view, FocusDispatchScope.Kind.WINDOW_VISIBILITY, 8);
             FocusDispatchScope agg = FocusDispatchScope.enter(view, FocusDispatchScope.Kind.VISIBILITY_AGGREGATED, false)) {
            assertTrue(FocusDispatchScope.actual(activity, FocusDispatchScope.Kind.MULTI_WINDOW, false));
            assertTrue(FocusDispatchScope.actual(activity, FocusDispatchScope.Kind.PIP, false));
            assertEquals(8, FocusDispatchScope.actualInt(view, FocusDispatchScope.Kind.WINDOW_VISIBILITY, 0));
            assertFalse(FocusDispatchScope.actual(view, FocusDispatchScope.Kind.VISIBILITY_AGGREGATED, true));
            // Independent from WINDOW focus scope.
            assertTrue(FocusDispatchScope.actual(view, WINDOW, true));
        }
        assertEquals(0, FocusDispatchScope.actualInt(view, FocusDispatchScope.Kind.WINDOW_VISIBILITY, 0));
    }
}
