package com.whoiswei.bushinailong.probe;

import android.app.Instrumentation;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;

/** Bounded test-only accessibility action when a ROM drops shell touchscreen taps. */
final class UiControl {
    private UiControl() {}

    static void run(Instrumentation instrumentation, Bundle arguments, Bundle result) {
        String expected = arguments.getString("uiPackage");
        String label = arguments.getString("uiText");
        boolean setText = "setText".equals(arguments.getString("uiControl"));
        if (expected == null || label == null || !setText && label.isEmpty()) {
            throw new IllegalArgumentException("uiPackage and exact uiText are required");
        }
        long deadline = SystemClock.elapsedRealtime() + 5000;
        String observed = "";
        while (SystemClock.elapsedRealtime() < deadline) {
            AccessibilityNodeInfo root = instrumentation.getUiAutomation().getRootInActiveWindow();
            if (root == null) {
                SystemClock.sleep(100);
                continue;
            }
            if (!TextUtils.equals(expected, root.getPackageName())) {
                throw new AssertionError("Active window is not the requested test UI: " + root.getPackageName());
            }
            ArrayDeque<AccessibilityNodeInfo> pending = new ArrayDeque<>();
            pending.add(root);
            StringBuilder labels = new StringBuilder();
            while (!pending.isEmpty()) {
                AccessibilityNodeInfo found = pending.removeFirst();
                for (int child = 0; child < found.getChildCount(); child++) {
                    AccessibilityNodeInfo next = found.getChild(child);
                    if (next != null) pending.addLast(next);
                }
                if (found.getText() != null) labels.append('[').append(found.getText()).append(']');
                if (setText && found.isEditable()) {
                    Bundle text = new Bundle();
                    text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, label);
                    if (!found.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text)) {
                        throw new AssertionError("UI rejected the text action");
                    }
                    result.putString("stream", "Editable test UI text set: package=" + expected + "\n");
                    return;
                }
                if (!TextUtils.equals(label, found.getText()) && !TextUtils.equals(label, found.getContentDescription())) {
                    continue;
                }
                AccessibilityNodeInfo node = found;
                while (node != null && !node.isClickable()) node = node.getParent();
                if (node == null || !node.isEnabled()) continue;
                boolean clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                result.putBoolean("ui_action_accepted", clicked);
                result.putString("stream", "Exact accessibility click: package=" + expected
                        + " text=" + label + " accepted=" + clicked + "\n");
                if (!clicked) throw new AssertionError("UI rejected the click action");
                return;
            }
            observed = labels.toString();
            SystemClock.sleep(100);
        }
        throw new AssertionError("Requested exact clickable label was not found: requested="
                + label + " observed=" + observed);
    }

}
