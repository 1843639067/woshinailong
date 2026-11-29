package com.whoiswei.bushinailong.probe;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.InputMethodManager;
import java.io.InputStream;
import java.util.function.BooleanSupplier;

/** Exercises two different IME clients; the companion package is deliberately unscoped. */
final class ImeFocusRegression {
    private static final String PEER = "com.whoiswei.bushinailong.focuspeer";
    private ImeFocusRegression() {}

    static void run(Instrumentation instrumentation, boolean expectForeground, int seconds, Bundle result)
            throws Exception {
        if (seconds < 10 || seconds > 30) throw new IllegalArgumentException("IME observation must be 10..30 seconds");
        UiAutomation automation = instrumentation.getUiAutomation();
        AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        automation.setServiceInfo(info);
        FocusProbeActivity activity = null;
        try {
            activity = (FocusProbeActivity) instrumentation.startActivitySync(new Intent(
                    instrumentation.getTargetContext(), FocusProbeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            FocusProbeActivity target = activity;
            await(instrumentation, () -> target.realWindowFocus() && target.realTopResumedActivity(),
                    "primary did not gain real focus");
            FocusRegression.onMain(instrumentation, () -> {
                if (!target.getSystemService(InputMethodManager.class).showSoftInput(target.editor,
                        InputMethodManager.SHOW_IMPLICIT)) throw new AssertionError("Focused editor rejected by IME");
            });
            await(instrumentation, () -> keyboardVisible(automation), "primary keyboard did not become visible");
            int[] before = FocusRegression.losses(instrumentation, target);
            shell(automation, "am start --user 0 --windowingMode 1 --ez keyboard true -n "
                    + PEER + "/" + PEER + ".PeerActivity");
            await(instrumentation, () -> !target.realWindowFocus() && !target.realTopResumedActivity()
                    && peerFocused(automation) && keyboardVisible(automation), "peer did not take focus and keyboard");
            Bundle ready = new Bundle();
            ready.putString("stream", "CROSS_PROCESS_IME_READY\n");
            instrumentation.sendStatus(0, ready);
            int rejected = 0;
            for (int attempt = 0; attempt < seconds * 4; attempt++) {
                FocusRegression.onMain(instrumentation, () -> {
                    if (target.realWindowFocus() || target.realTopResumedActivity()
                            || !peerFocused(automation) || !keyboardVisible(automation)) {
                        throw new AssertionError("Background target took focus or keyboard from the peer");
                    }
                    if (target.hasWindowFocus() != expectForeground || target.editor.hasWindowFocus() != expectForeground
                            || target.windowFocused != expectForeground || target.topResumed != expectForeground) {
                        throw new AssertionError("Application perception did not follow foreground rule");
                    }
                    if (target.getSystemService(InputMethodManager.class).showSoftInput(target.editor, 0)) {
                        throw new AssertionError("Background target was accepted by the IME");
                    }
                });
                rejected++;
                SystemClock.sleep(250);
            }
            int[] after = FocusRegression.losses(instrumentation, target);
            for (int index = 0; index < after.length; index++) {
                if (expectForeground && after[index] != before[index]
                        || !expectForeground && after[index] <= before[index]) {
                    throw new AssertionError("Cross-process focus loss channel " + index + " did not follow the rule");
                }
            }
            shell(automation, "am force-stop " + PEER);
            await(instrumentation, () -> target.realWindowFocus() && target.realTopResumedActivity(),
                    "primary did not recover real focus");
            FocusRegression.onMain(instrumentation, () -> {
                if (!target.getSystemService(InputMethodManager.class).showSoftInput(target.editor,
                        InputMethodManager.SHOW_IMPLICIT)) throw new AssertionError("Primary IME did not recover");
            });
            await(instrumentation, () -> keyboardVisible(automation), "primary keyboard did not recover");
            result.putBoolean("expect_foreground", expectForeground);
            result.putInt("background_ime_requests_rejected", rejected);
            result.putInt("cross_process_observation_seconds", seconds);
            result.putBoolean("keyboard_recovered", true);
            result.putInt("window_focus_loss_callbacks", after[0] - before[0]);
            result.putInt("top_resumed_loss_callbacks", after[1] - before[1]);
            result.putInt("view_focus_loss_callbacks", after[2] - before[2]);
            result.putInt("view_dispatch_loss_callbacks", after[3] - before[3]);
            result.putInt("observer_focus_loss_callbacks", after[4] - before[4]);
            result.putString("stream", "Cross-process IME regression passed; app perception=" + expectForeground
                    + "; background requests rejected=" + rejected + "; keyboard recovered\n");
        } finally {
            shell(automation, "am force-stop " + PEER);
            FocusProbeActivity target = activity;
            FocusRegression.onMain(instrumentation, () -> { if (target != null) target.finish(); });
        }
    }

    private static boolean peerFocused(UiAutomation automation) {
        var root = automation.getRootInActiveWindow();
        return root != null && PEER.contentEquals(root.getPackageName());
    }

    private static boolean keyboardVisible(UiAutomation automation) {
        for (AccessibilityWindowInfo window : automation.getWindows()) {
            if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return true;
        }
        return false;
    }

    private static void await(Instrumentation instrumentation, BooleanSupplier condition, String message) {
        long deadline = SystemClock.elapsedRealtime() + 8000;
        while (SystemClock.elapsedRealtime() < deadline) {
            boolean[] ready = {false};
            FocusRegression.onMain(instrumentation, () -> ready[0] = condition.getAsBoolean());
            if (ready[0]) return;
            SystemClock.sleep(50);
        }
        throw new AssertionError(message);
    }

    private static void shell(UiAutomation automation, String command) throws Exception {
        try (ParcelFileDescriptor descriptor = automation.executeShellCommand(command);
             InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
            while (output.read() != -1) { /* Wait for the owned fixture command to finish. */ }
        }
    }
}
