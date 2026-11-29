package com.whoiswei.bushinailong.hook;

import android.content.pm.ApplicationInfo;
import android.view.WindowManager;
import com.whoiswei.bushinailong.config.Rule;

/** Only transient, system-owned screenshot windows may retain the underlying app's focus. */
final class ScreenshotFocusPolicy {
    private ScreenshotFocusPolicy() {}

    static boolean protects(Rule rule) {
        return rule != null && (rule.privacy || rule.hideCapture);
    }

    static boolean trustedOwner(int sessionUid, int processUid, int processFlags, boolean internalWindows,
                                String processPackage, String windowPackage) {
        return sessionUid > 0 && sessionUid == processUid && internalWindows
                && (processFlags & ApplicationInfo.FLAG_SYSTEM) != 0 && windowPackage != null
                && windowPackage.equals(processPackage);
    }

    static boolean transientOverlay(boolean trusted, String pkg, int type, CharSequence title) {
        if (!trusted || type < WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW
                || type > WindowManager.LayoutParams.LAST_SYSTEM_WINDOW || title == null) return false;
        boolean animationType = type == 2020 || type == 2024 || type == 2036;
        if ("com.miui.screenshot".equals(pkg)) {
            return animationType && "ScreenshotAnimation".contentEquals(title);
        }
        if (!"com.android.systemui".equals(pkg)) return false;
        return type == 2036 && "Screenshot".contentEquals(title)
                || animationType && "ScreenshotAnimation".contentEquals(title);
    }

    static int flags(int original, boolean protect) {
        return protect ? original | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE : original;
    }

    static WindowManager.LayoutParams nonFocusableCopy(WindowManager.LayoutParams original) {
        WindowManager.LayoutParams copy = new WindowManager.LayoutParams();
        copy.copyFrom(original);
        copy.flags = flags(original.flags, true);
        return copy;
    }
}
