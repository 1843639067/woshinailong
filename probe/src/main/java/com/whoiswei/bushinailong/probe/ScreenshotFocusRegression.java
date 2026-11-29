package com.whoiswei.bushinailong.probe;

import android.app.Instrumentation;
import android.app.ActivityOptions;
import android.app.UiAutomation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.content.ComponentName;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.InputStream;

/** Measures native screenshot entry points and keeps real and app-visible focus separate. */
final class ScreenshotFocusRegression {
    private ScreenshotFocusRegression() {}

    static void run(Instrumentation instrumentation, boolean assertNoLoss, int cycles, int windowingMode,
                    boolean withPeer, boolean peerFocused, int externalWaitSeconds, String focusSetup,
                    String screenshotEntry, Bundle result)
            throws Exception {
        if (cycles < 1 || cycles > 6) throw new IllegalArgumentException("Screenshot cycles must be 1..6");
        if (externalWaitSeconds != 0 && (externalWaitSeconds < 10 || externalWaitSeconds > 120)) {
            throw new IllegalArgumentException("External capture observation must be 10..120 seconds");
        }
        if (!"touch".equals(focusSetup) && !"task".equals(focusSetup)) {
            throw new IllegalArgumentException("Focus setup must be touch or task");
        }
        if (!"sysrq".equals(screenshotEntry) && !"keycombination".equals(screenshotEntry)) {
            throw new IllegalArgumentException("Screenshot entry must be sysrq or keycombination");
        }
        if (windowingMode != 1 && windowingMode != 5) {
            throw new IllegalArgumentException("Only fullscreen (1) or freeform (5) fixtures are supported");
        }
        FocusProbeActivity activity = null;
        try {
            var automation = instrumentation.getUiAutomation();
            if (withPeer) {
                AccessibilityServiceInfo info = automation.getServiceInfo();
                info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                automation.setServiceInfo(info);
            }
            ActivityOptions options = ActivityOptions.makeBasic();
            ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(options, windowingMode);
            activity = (FocusProbeActivity) instrumentation.startActivitySync(new Intent(
                    instrumentation.getTargetContext(), FocusProbeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options.toBundle());
            FocusProbeActivity target = activity;
            long deadline = SystemClock.elapsedRealtime() + 8000;
            boolean[] focused = {false};
            while (SystemClock.elapsedRealtime() < deadline) {
                instrumentation.runOnMainSync(() -> focused[0] = target.realWindowFocus()
                        && target.realTopResumedActivity() && FocusProbeActivity.realWindowFocus(target.editor));
                if (focused[0]) break;
                SystemClock.sleep(50);
            }
            if (!focused[0]) throw new AssertionError("Probe never gained real focus");
            instrumentation.runOnMainSync(() -> target.editor.setShowSoftInputOnFocus(false));
            int[] actualMode = {0};
            instrumentation.runOnMainSync(() -> {
                try {
                    Object configuration = target.getResources().getConfiguration();
                    Object window = configuration.getClass().getField("windowConfiguration").get(configuration);
                    actualMode[0] = (Integer) window.getClass().getMethod("getWindowingMode").invoke(window);
                } catch (ReflectiveOperationException error) {
                    throw new IllegalStateException("Cannot verify the actual fixture windowing mode", error);
                }
            });
            result.putInt("requested_windowing_mode", windowingMode);
            result.putInt("actual_windowing_mode", actualMode[0]);
            if (actualMode[0] != windowingMode) throw new AssertionError("Requested fixture windowing mode was ignored");
            if (withPeer) {
                result.putString("focus_setup", focusSetup);
                var metrics = target.getResources().getDisplayMetrics();
                shell(automation, "am start --user 0 --windowingMode 5 -n "
                        + "com.whoiswei.bushinailong.focuspeer/com.whoiswei.bushinailong.focuspeer.PeerActivity");
                SystemClock.sleep(2500);
                int peerTask = focusedPeerTask(automation, result);
                shell(automation, "am task resize " + peerTask + " " + (metrics.widthPixels / 5)
                        + " " + (metrics.heightPixels / 8) + " " + (metrics.widthPixels * 3 / 4)
                        + " " + (metrics.heightPixels * 5 / 8));
                SystemClock.sleep(1500);
                if (!peerFocused) {
                    if ("task".equals(focusSetup)) focusOwnedProbeTask(automation, target.getTaskId());
                    else {
                        int x = metrics.widthPixels * 9 / 10;
                        int y = metrics.heightPixels * 4 / 5;
                        shell(automation, "input touchscreen tap " + x + " " + y);
                    }
                    SystemClock.sleep(800);
                }
                boolean[] state = new boolean[3];
                instrumentation.runOnMainSync(() -> {
                    state[0] = target.realWindowFocus();
                    state[1] = target.realTopResumedActivity();
                    state[2] = FocusProbeActivity.realWindowFocus(target.editor);
                });
                result.putBoolean("peer_visible", peerVisible(automation));
                result.putBoolean("target_visible", windowVisible(automation, "com.whoiswei.bushinailong.probe"));
                Rect peerBounds = windowBounds(automation, "com.whoiswei.bushinailong.focuspeer");
                result.putString("peer_bounds", String.valueOf(peerBounds));
                result.putBoolean("target_initial_window_focus", state[0]);
                result.putBoolean("target_initial_top_resumed", state[1]);
                result.putBoolean("target_initial_editor_window_focus", state[2]);
                if (!peerVisible(automation) || !windowVisible(automation, "com.whoiswei.bushinailong.probe")
                        || state[0] == peerFocused || !peerFocused && !state[2] || peerBounds == null
                        || peerBounds.width() >= metrics.widthPixels * 9 / 10
                                && peerBounds.height() >= metrics.heightPixels * 9 / 10) {
                    throw new AssertionError("Independent floating peer visibility/focus setup failed");
                }
            }
            int[] before = counters(instrumentation, target);
            result.putLong("screenshot_start_uptime", SystemClock.uptimeMillis());
            result.putString("screenshot_entry", externalWaitSeconds > 0 ? "external" : screenshotEntry);
            if (externalWaitSeconds > 0) {
                Log.i("BushiNailongFocusProbe", "EXTERNAL_CAPTURE_READY uptime=" + SystemClock.uptimeMillis());
                Bundle ready = new Bundle();
                ready.putString("stream", "EXTERNAL_CAPTURE_READY\n");
                instrumentation.sendStatus(0, ready);
                SystemClock.sleep(externalWaitSeconds * 1000L);
            } else {
                for (int cycle = 0; cycle < cycles; cycle++) {
                    instrumentation.runOnMainSync(() -> focused[0] = target.realWindowFocus()
                            && target.realTopResumedActivity() && FocusProbeActivity.realWindowFocus(target.editor));
                    if (!withPeer && !focused[0]) throw new AssertionError("Probe lost foreground before screenshot injection");
                    shell(automation, "keycombination".equals(screenshotEntry)
                            ? "input keycombination -t 250 25 26" : "input keyevent 120");
                    SystemClock.sleep(3500);
                }
            }
            int[] after = counters(instrumentation, target);
            result.putInt("native_screenshot_cycles", externalWaitSeconds > 0 ? 0 : cycles);
            result.putInt("external_observation_seconds", externalWaitSeconds);
            result.putInt("screenshot_window_focus_losses", after[0] - before[0]);
            result.putInt("screenshot_top_resumed_losses", after[1] - before[1]);
            result.putInt("screenshot_pause_callbacks", after[2] - before[2]);
            result.putInt("screenshot_stop_callbacks", after[3] - before[3]);
            result.putInt("screen_capture_callbacks", after[4] - before[4]);
            if (assertNoLoss && (after[0] != before[0] || after[1] != before[1]
                    || after[2] != before[2] || after[3] != before[3])) {
                throw new AssertionError("Screenshot caused application-visible focus or lifecycle loss");
            }
            result.putString("stream", "Screenshot focus observation complete; entry="
                    + result.getString("screenshot_entry") + " no-loss assertion=" + assertNoLoss
                    + "; screenshot creation needs independent image evidence\n");
        } finally {
            if (withPeer) {
                try { shell(instrumentation.getUiAutomation(), "am force-stop com.whoiswei.bushinailong.focuspeer"); }
                catch (Exception ignored) { /* The host also verifies fixture cleanup. */ }
            }
            FocusProbeActivity target = activity;
            instrumentation.runOnMainSync(() -> { if (target != null) target.finish(); });
        }
    }

    private static void shell(UiAutomation automation, String command) throws Exception {
        try (ParcelFileDescriptor descriptor = automation.executeShellCommand(command);
             InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
            while (output.read() != -1) { /* Wait for the shell command to finish. */ }
        }
    }

    private static boolean peerVisible(UiAutomation automation) {
        return windowVisible(automation, "com.whoiswei.bushinailong.focuspeer");
    }

    private static boolean windowVisible(UiAutomation automation, String pkg) {
        return windowBounds(automation, pkg) != null;
    }

    private static Rect windowBounds(UiAutomation automation, String pkg) {
        for (AccessibilityWindowInfo window : automation.getWindows()) {
            var root = window.getRoot();
            Rect bounds = new Rect();
            window.getBoundsInScreen(bounds);
            if (!bounds.isEmpty() && root != null && root.getPackageName() != null
                    && pkg.contentEquals(root.getPackageName())) return bounds;
        }
        return null;
    }

    private static int focusedPeerTask(UiAutomation automation, Bundle result) throws Exception {
        automation.adoptShellPermissionIdentity();
        try {
            Object service = Class.forName("android.app.ActivityTaskManager")
                    .getMethod("getService").invoke(null);
            Object task = Class.forName("android.app.IActivityTaskManager")
                    .getMethod("getFocusedRootTaskInfo").invoke(service);
            if (task == null) throw new AssertionError("Floating peer has no focused task");
            ComponentName top = (ComponentName) task.getClass().getField("topActivity").get(task);
            if (top == null || !"com.whoiswei.bushinailong.focuspeer".equals(top.getPackageName())) {
                throw new AssertionError("Refusing to resize a task not owned by the floating fixture");
            }
            int mode = (Integer) task.getClass().getMethod("getWindowingMode").invoke(task);
            result.putInt("actual_peer_windowing_mode", mode);
            if (mode != 5) throw new AssertionError("Peer is not a real freeform task");
            return task.getClass().getField("taskId").getInt(task);
        } finally { automation.dropShellPermissionIdentity(); }
    }

    private static void focusOwnedProbeTask(UiAutomation automation, int taskId) throws Exception {
        if (taskId < 0) throw new AssertionError("Probe has no task");
        automation.adoptShellPermissionIdentity();
        try {
            Object service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            Class.forName("android.app.IActivityTaskManager").getMethod("setFocusedTask", int.class)
                    .invoke(service, taskId);
        } finally { automation.dropShellPermissionIdentity(); }
    }

    private static int[] counters(Instrumentation instrumentation, FocusProbeActivity activity) {
        int[] values = new int[5];
        instrumentation.runOnMainSync(() -> {
            values[0] = activity.lostWindowFocus;
            values[1] = activity.lostTopResumed;
            values[2] = activity.paused;
            values[3] = activity.stopped;
            values[4] = activity.captureCallbacks;
        });
        return values;
    }
}
