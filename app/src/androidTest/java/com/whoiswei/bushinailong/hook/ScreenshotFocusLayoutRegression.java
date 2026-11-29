package com.whoiswei.bushinailong.hook;

import android.graphics.PixelFormat;
import android.os.Binder;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import java.lang.reflect.Field;

final class ScreenshotFocusLayoutRegression {
    private ScreenshotFocusLayoutRegression() {}

    static void run(Bundle result) throws Exception {
        WindowManager.LayoutParams original = new WindowManager.LayoutParams(
                731, 853, 2024, WindowManager.LayoutParams.FLAG_SECURE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
                PixelFormat.TRANSLUCENT);
        original.packageName = "com.miui.screenshot";
        original.setTitle("ScreenshotAnimation");
        original.token = new Binder();
        original.gravity = Gravity.TOP | Gravity.END;
        original.alpha = 0.75f;
        original.dimAmount = 0.37f;
        original.x = 23;
        original.y = 47;
        int flags = original.flags;
        Field extra = null;
        try {
            extra = WindowManager.LayoutParams.class.getField("extraFlags");
            extra.setInt(original, extra.getInt(original) | 0x800000);
        } catch (NoSuchFieldException absent) { /* This extension is specific to MIUI. */ }
        WindowManager.LayoutParams copy = ScreenshotFocusPolicy.nonFocusableCopy(original);
        check(original.flags == flags, "caller-owned flags were changed");
        check((copy.flags ^ flags) == WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                "only the non-focusable flag may change");
        check(copy.token == original.token, "original window token retained");
        WindowManager.LayoutParams expected = new WindowManager.LayoutParams();
        expected.copyFrom(original);
        check(expected.copyFrom(copy) == WindowManager.LayoutParams.FLAGS_CHANGED,
                "non-focus window properties changed");
        if (extra != null) check(extra.getInt(copy) == extra.getInt(original), "MIUI extra flags retained");
        result.putBoolean("miui_extra_flags_checked", extra != null);
        result.putInt("original_window_flags", flags);
        result.putInt("protected_window_flags", copy.flags);
        result.putString("stream", "Screenshot window copy passed: only FLAG_NOT_FOCUSABLE changed\n");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
