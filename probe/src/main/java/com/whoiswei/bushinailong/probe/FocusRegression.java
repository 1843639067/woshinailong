package com.whoiswei.bushinailong.probe;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.inputmethod.InputMethodManager;
import java.util.function.BooleanSupplier;
import java.util.concurrent.atomic.AtomicReference;

/** Tests real window transitions, both without spoofing and in an LSPosed scoped process. */
final class FocusRegression {
    private static final int CYCLES = 4;
    private FocusRegression() {}

    static void run(Instrumentation instrumentation, boolean expectForeground, Bundle result) {
        FocusProbeActivity primary = null;
        FocusPeerActivity peer = null;
        try {
            primary = (FocusProbeActivity) instrumentation.startActivitySync(new Intent(
                    instrumentation.getTargetContext(), FocusProbeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            FocusProbeActivity first = primary;
            await(instrumentation, () -> first.realWindowFocus() && first.realTopResumedActivity(),
                    "primary gained real framework focus");
            int[] initialLosses = losses(instrumentation, first);
            int backgroundImeRequests = 0;
            for (int cycle = 0; cycle < CYCLES; cycle++) {
                peer = (FocusPeerActivity) instrumentation.startActivitySync(new Intent(
                        instrumentation.getTargetContext(), FocusPeerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                FocusPeerActivity second = peer;
                await(instrumentation, () -> second.realWindowFocus() && second.realTopResumedActivity()
                        && !first.realWindowFocus() && !first.realTopResumedActivity(),
                        "peer owns real framework focus");
                onMain(instrumentation, () -> {
                    check(first.hasWindowFocus() == expectForeground, "Activity query follows the selected rule");
                    check(first.getWindow().getDecorView().hasWindowFocus() == expectForeground,
                            "application DecorView query follows the selected rule");
                    check(first.editor.hasWindowFocus() == expectForeground,
                            "application editor query follows the selected rule");
                    check(!FocusProbeActivity.realWindowFocus(first.editor), "editor AttachInfo remains unfocused");
                    check(first.windowFocused == expectForeground, "Activity callback follows the selected rule");
                    check(first.topResumed == expectForeground, "top-resumed callback follows the selected rule");
                    check(first.editor.callbackFocused == expectForeground, "custom View callback follows the rule");
                    check(first.editor.dispatchFocused == expectForeground, "custom View dispatch follows the rule");
                    check(first.observerFocused == expectForeground, "ViewTreeObserver listener follows the rule");
                    check(second.getWindow().getDecorView().hasWindowFocus(), "peer owns real focus");
                    InputMethodManager ime = first.getSystemService(InputMethodManager.class);
                    check(!ime.showSoftInput(first.editor, 0), "background editor cannot take the IME");
                });
                backgroundImeRequests++;
                int[] currentLosses = losses(instrumentation, first);
                for (int index = 0; index < currentLosses.length; index++) {
                    check(expectForeground ? currentLosses[index] == initialLosses[index]
                                    : currentLosses[index] >= initialLosses[index] + cycle + 1,
                            "focus loss channel " + index + " respects the selected rule");
                }
                onMain(instrumentation, () -> {
                    second.finish();
                });
                peer = null;
                await(instrumentation, () -> first.realWindowFocus() && first.realTopResumedActivity()
                        && FocusProbeActivity.realWindowFocus(first.editor), "primary reacquired real focus");
            }
            int[] finalLosses = losses(instrumentation, first);
            result.putInt("focus_cycles", CYCLES);
            result.putBoolean("expect_foreground_query", expectForeground);
            result.putInt("window_focus_loss_callbacks", finalLosses[0] - initialLosses[0]);
            result.putInt("top_resumed_loss_callbacks", finalLosses[1] - initialLosses[1]);
            result.putInt("view_focus_loss_callbacks", finalLosses[2] - initialLosses[2]);
            result.putInt("view_dispatch_loss_callbacks", finalLosses[3] - initialLosses[3]);
            result.putInt("observer_focus_loss_callbacks", finalLosses[4] - initialLosses[4]);
            result.putInt("background_ime_requests_rejected", backgroundImeRequests);
            result.putString("stream", "Focus regression passed: application perception=" + expectForeground
                    + "; real AttachInfo/top-resumed changed normally; background IME requests rejected; cycles="
                    + CYCLES + "\n");
        } finally {
            FocusProbeActivity first = primary;
            FocusPeerActivity second = peer;
            onMain(instrumentation, () -> {
                if (second != null) second.finish();
                if (first != null) first.finish();
            });
        }
    }

    static int[] losses(Instrumentation instrumentation, FocusProbeActivity activity) {
        int[] values = new int[5];
        onMain(instrumentation, () -> {
            values[0] = activity.lostWindowFocus;
            values[1] = activity.lostTopResumed;
            values[2] = activity.editor.lostCallbacks;
            values[3] = activity.editor.lostDispatches;
            values[4] = activity.lostObserverFocus;
        });
        return values;
    }

    private static void await(Instrumentation instrumentation, BooleanSupplier condition, String message) {
        long deadline = SystemClock.elapsedRealtime() + 8000;
        while (SystemClock.elapsedRealtime() < deadline) {
            boolean[] matched = {false};
            onMain(instrumentation, () -> matched[0] = condition.getAsBoolean());
            if (matched[0]) return;
            SystemClock.sleep(50);
        }
        throw new AssertionError("Timed out: " + message);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    static void onMain(Instrumentation instrumentation, Runnable action) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try { action.run(); }
            catch (Throwable error) { failure.set(error); }
        });
        Throwable error = failure.get();
        if (error instanceof Error fatal) throw fatal;
        if (error instanceof RuntimeException runtime) throw runtime;
        if (error != null) throw new IllegalStateException("Main-thread probe failed", error);
    }
}
