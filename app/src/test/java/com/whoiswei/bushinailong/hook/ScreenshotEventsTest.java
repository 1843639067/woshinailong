package com.whoiswei.bushinailong.hook;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ScreenshotEventsTest {
    @Test public void identifiesVendorAndAppNotifications() {
        for (String action : new String[] {"miui.intent.action.SCREENSHOT", "com.oplus.intent.action.SCREEN_SHOT",
                "com.oppo.intent.action.SCREEN_SHOT", "com.android.systemui.SCREENSHOT",
                "example.action.SCREENSHOT_TAKEN", "example.SCREEN_CAPTURE_FINISHED",
                "example.ACTION_SCREENSHOT_SUCCESS", "com.oplus.screenshot.intent.PREVIEW",
                "ScreenshotComplete", "action_orderdetail_screenshot", "orderlist_screenshot",
                "com.taobao.pink.feedback.action.screenshot"}) {
            assertTrue(action, ScreenshotEvents.isNotification(action));
        }
    }
    @Test public void doesNotTreatAnOrderScreenshotCommandAsANotification() {
        assertFalse(ScreenshotEvents.isNotification("action_take_orderdetail_screenshot"));
        assertFalse(ScreenshotEvents.isNotification("action_share_orderdetail_screenshot"));
    }

    @Test public void doesNotMatchAnUnrelatedEventInAScreenshotPackage() {
        for (String action : new String[] {"com.screenshot.camera.NEW_PHOTO", "android.intent.action.SCREEN_ON",
                "android.intent.action.SCREEN_OFF", "android.intent.action.USER_PRESENT", "example.CAPTURE"}) {
            assertFalse(action, ScreenshotEvents.isNotification(action));
        }
        assertFalse(ScreenshotEvents.isNotification(null));
        assertFalse(ScreenshotEvents.isNotification("com.oplus.screenshot.intent.PREVIEW_SHARE"));
    }

    @Test public void leavesScreenshotCommandsAndSharingAlone() {
        for (String action : new String[] {"example.TAKE_SCREENSHOT", "example.SCREENSHOT_SHARE",
                "example.SCREENSHOT_DELETE", "example.SCREENSHOT_EDIT", "example.SCREENSHOT_REQUEST",
                "example.START_SCREEN_CAPTURE", "example.SCREENSHOT_CANCEL"}) {
            assertFalse(action, ScreenshotEvents.isNotification(action));
        }
    }

    @Test public void genericNewImageEventsNeedMetadata() {
        assertTrue(ScreenshotEvents.carriesNewImage("android.hardware.action.NEW_PICTURE"));
        assertTrue(ScreenshotEvents.carriesNewImage("android.intent.action.MEDIA_SCANNER_SCAN_FILE"));
        assertFalse(ScreenshotEvents.carriesNewImage("android.intent.action.SCREEN_ON"));
        assertFalse(ScreenshotEvents.carriesNewImage(null));
    }
}
