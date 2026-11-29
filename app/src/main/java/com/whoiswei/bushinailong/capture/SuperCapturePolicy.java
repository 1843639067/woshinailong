package com.whoiswei.bushinailong.capture;

import com.whoiswei.bushinailong.config.Rule;

public final class SuperCapturePolicy {
    private SuperCapturePolicy() {}
    public static boolean selected(Rule rule, String pkg, int uid) {
        return rule.superCapture && pkg != null && !pkg.isEmpty() && !"android".equals(pkg)
                && uid > 0 && uid < 100000; // Only primary-user clipboard/rules are managed here.
    }
}
