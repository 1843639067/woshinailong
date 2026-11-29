package com.whoiswei.bushinailong.hook;

import java.util.Locale;
import java.util.Set;

/** Match notification actions, not a package name or a command to share/delete a screenshot. */
final class ScreenshotEvents {
    private static final Set<String> COMMANDS = Set.of(
            "take", "start", "request", "share", "edit", "delete", "cancel", "stop");
    private ScreenshotEvents() {}

    static boolean isNotification(String action) {
        if (action == null) return false;
        if ("com.oplus.screenshot.intent.PREVIEW".equals(action) || "ScreenshotComplete".equals(action)) return true;
        String event = action.substring(action.lastIndexOf('.') + 1)
                .toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (event.startsWith("action_")) event = event.substring(7);
        for (String word : event.split("_")) {
            if (COMMANDS.contains(word)) return false;
        }
        return event.equals("screenshot") || event.startsWith("screenshot_")
                || event.equals("screen_shot") || event.startsWith("screen_shot_")
                || event.equals("screen_capture") || event.startsWith("screen_capture_")
                || event.equals("screencapture") || event.startsWith("screencapture_")
                || event.endsWith("_screenshot");
    }

    static boolean carriesNewImage(String action) {
        return "android.hardware.action.NEW_PICTURE".equals(action)
                || "com.android.camera.NEW_PICTURE".equals(action)
                || "android.intent.action.MEDIA_SCANNER_SCAN_FILE".equals(action);
    }
}
