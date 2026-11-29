package com.whoiswei.bushinailong.hook;

import android.content.pm.ApplicationInfo;
import android.view.WindowManager;
import com.whoiswei.bushinailong.config.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ScreenshotFocusPolicyTest {
    @Test public void privacyAndCaptureRulesProtectFocusWithoutReinterpretingTheForegroundBit() {
        for (int bits = 0; bits < 64; bits++) {
            assertEquals((bits & 5) != 0, ScreenshotFocusPolicy.protects(Rule.fromBits(bits)));
        }
        assertFalse(ScreenshotFocusPolicy.protects(null));
    }

    @Test public void hyperOsTransientAnimationIsRecognized() {
        assertTrue(ScreenshotFocusPolicy.transientOverlay(true, "com.miui.screenshot", 2024, "ScreenshotAnimation"));
        assertTrue(ScreenshotFocusPolicy.transientOverlay(true, "com.miui.screenshot", 2020,
                new StringBuilder("ScreenshotAnimation")));
    }

    @Test public void aospScreenshotAndOlderSystemUiAnimationAreRecognized() {
        assertTrue(ScreenshotFocusPolicy.transientOverlay(true, "com.android.systemui", 2036, "Screenshot"));
        assertTrue(ScreenshotFocusPolicy.transientOverlay(true, "com.android.systemui", 2024, "ScreenshotAnimation"));
    }

    @Test public void systemScreenshotAppsDoNotHaveToUseUid1000() {
        assertTrue(ScreenshotFocusPolicy.trustedOwner(10151, 10151, ApplicationInfo.FLAG_SYSTEM, true,
                "com.miui.screenshot", "com.miui.screenshot"));
        assertTrue(ScreenshotFocusPolicy.trustedOwner(1000, 1000, ApplicationInfo.FLAG_SYSTEM, true,
                "com.android.systemui", "com.android.systemui"));
        assertTrue(ScreenshotFocusPolicy.trustedOwner(1010151, 1010151, ApplicationInfo.FLAG_SYSTEM, true,
                "com.miui.screenshot", "com.miui.screenshot"));
    }

    @Test public void appWindowsCannotSpoofScreenshotOwnership() {
        assertFalse(ScreenshotFocusPolicy.transientOverlay(false, "com.miui.screenshot", 2024, "ScreenshotAnimation"));
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "unrelated.app", 2024, "ScreenshotAnimation"));
        assertFalse(ScreenshotFocusPolicy.trustedOwner(10334, 10334, 0, true,
                "com.miui.screenshot", "com.miui.screenshot"));
        assertFalse(ScreenshotFocusPolicy.trustedOwner(10334, 10334, ApplicationInfo.FLAG_SYSTEM, true,
                "unrelated.app", "com.miui.screenshot"));
        assertFalse(ScreenshotFocusPolicy.trustedOwner(10151, 1000, ApplicationInfo.FLAG_SYSTEM, true,
                "com.miui.screenshot", "com.miui.screenshot"));
        assertFalse(ScreenshotFocusPolicy.trustedOwner(10151, 10151, ApplicationInfo.FLAG_SYSTEM, false,
                "com.miui.screenshot", "com.miui.screenshot"));
        assertFalse(ScreenshotFocusPolicy.trustedOwner(0, 0, ApplicationInfo.FLAG_SYSTEM, true,
                "com.miui.screenshot", "com.miui.screenshot"));
        assertFalse(ScreenshotFocusPolicy.trustedOwner(10151, 10151, ApplicationInfo.FLAG_SYSTEM, true,
                "com.miui.screenshot", null));
    }

    @Test public void editorsAndInteractiveSelectorsRetainNormalFocus() {
        for (String title : new String[] {"GlobalScreenshotShow", "PartialScreenshot",
                "ScreenshotSelector", "ScreenEditorActivity", "NotificationShade"}) {
            assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.miui.screenshot", 2024, title));
            assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.android.systemui", 2036, title));
        }
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.miui.screenshot", 1, "ScreenshotAnimation"));
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.android.systemui", 1003, "Screenshot"));
    }

    @Test public void unknownTitlesAndOwnersAreNotExpandedToAllSystemWindows() {
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, null, 2024, "ScreenshotAnimation"));
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.miui.screenshot", 2024, null));
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.miui.screenshot", 2024, "ScreenshotAnimation2"));
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.miui.screenshot", 3000, "ScreenshotAnimation"));
    }

    @Test public void ordinarySystemDialogsAreNotSelectedEvenWithAMatchingTitle() {
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.miui.screenshot", 2008, "ScreenshotAnimation"));
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.android.systemui", 2008, "Screenshot"));
        assertFalse(ScreenshotFocusPolicy.transientOverlay(true, "com.android.systemui", 2024, "Screenshot"));
    }

    @Test public void onlyTheNonFocusableBitChangesAndTouchAndSecurityFlagsRemain() {
        int original = WindowManager.LayoutParams.FLAG_SECURE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        int result = ScreenshotFocusPolicy.flags(original, true);
        assertEquals(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, result ^ original);
        assertEquals(original, result & original);
        assertEquals(0, result & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        assertEquals(result, ScreenshotFocusPolicy.flags(result, true));
    }

    @Test public void disabledProtectionLeavesAllOriginalFlagsUntouched() {
        assertEquals(0x1090520, ScreenshotFocusPolicy.flags(0x1090520, false));
        assertEquals(0x8c0728, ScreenshotFocusPolicy.flags(0x8c0728, false));
    }

    @Test public void layoutParameterPositionIsDerivedFromTheActualSignature() {
        assertEquals(2, ScreenshotFocusIsolation.paramsIndex(new Class<?>[] {
                Object.class, Object.class, WindowManager.LayoutParams.class, int.class, int.class}));
        assertEquals(3, ScreenshotFocusIsolation.paramsIndex(new Class<?>[] {
                Object.class, Object.class, int.class, WindowManager.LayoutParams.class, int.class, int.class}));
        assertEquals(-1, ScreenshotFocusIsolation.paramsIndex(new Class<?>[] {Object.class, int.class}));
    }
}
