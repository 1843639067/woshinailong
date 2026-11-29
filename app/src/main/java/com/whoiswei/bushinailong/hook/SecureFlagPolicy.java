package com.whoiswei.bushinailong.hook;

import com.whoiswei.bushinailong.config.Rule;

/** Shared-process windows must also belong to the selected application. */
final class SecureFlagPolicy {
    static final int FLAG_SECURE = 0x00002000;
    private SecureFlagPolicy() {}

    static boolean applies(Rule rule, String selectedPackage, String ownerPackage) {
        return rule.disableSecure && selectedPackage != null && !selectedPackage.isEmpty()
                && !"android".equals(selectedPackage) && selectedPackage.equals(ownerPackage);
    }

    static boolean acceptsLayoutOwner(String selectedPackage, String layoutPackage) {
        // WindowManager assigns missing ownership from the View's Context later in addView.
        return layoutPackage == null || layoutPackage.isEmpty() || selectedPackage.equals(layoutPackage);
    }

    static int clear(int flags) { return flags & ~FLAG_SECURE; }
}
