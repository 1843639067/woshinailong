package com.whoiswei.bushinailong.hook;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ScreenshotNamesTest {
    @Test public void recognizesCommonScreenshotPaths() {
        for (String name : new String[] {"Pictures/Screenshots/", "Screenshot_20261110.png",
                "screen-capture-1.jpg", "screen shot 1.png", "\u622a\u56fe_1.png",
                "\u622a\u5c4f_1.png"}) assertTrue(name, ScreenshotNames.isScreenshot(name));
    }
    @Test public void leavesOrdinaryPhotosAlone() {
        assertFalse(ScreenshotNames.isScreenshot("DCIM/Camera/IMG_1234.jpg"));
        assertFalse(ScreenshotNames.isScreenshot(null));
        assertFalse(ScreenshotNames.isScreenshot("Pictures/receipts/receipt.png"));
    }
    @Test public void neverFiltersOtherProviders() {
        assertTrue(ScreenshotNames.isMediaImages("media", "/external/images/media"));
        assertTrue(ScreenshotNames.isMediaImages("media", "/external/file"));
        assertFalse(ScreenshotNames.isMediaImages("media", "/external/video/media"));
        assertFalse(ScreenshotNames.isMediaImages("com.whoiswei.bushinailong.rules", "/rules"));
        assertFalse(ScreenshotNames.isMediaImages("contacts", "/images"));
    }
    @Test public void recognizesUserQualifiedAuthoritiesAndItemUris() {
        assertTrue(ScreenshotNames.isMediaImages("0@media", "/external/images/media/123"));
        assertTrue(ScreenshotNames.isMediaImages("10@media", "/external/file/123"));
        assertTrue(ScreenshotNames.isMediaItem("media", "/external/images/media/123"));
        assertFalse(ScreenshotNames.isMediaItem("media", "/external/images/media"));
    }
    @Test public void neverAppliesImageTableColumnsToThumbnailsOrOtherRoutes() {
        for (String path : new String[] {"/external/images/thumbnails", "/external/images2/media",
                "/external/file/not-an-id", "/external/images/media/123/extra", "/external/video/media"}) {
            assertFalse(path, ScreenshotNames.isMediaImages("media", path));
        }
        assertFalse(ScreenshotNames.isMediaImages("invalid@media", "/external/images/media"));
        assertFalse(ScreenshotNames.isMediaImages("media.evil", "/external/images/media"));
    }
    @Test public void compatibilityObserversIncludeCollectionRootsButNotVideos() {
        assertTrue(ScreenshotNames.isMediaObserver("media", ""));
        assertTrue(ScreenshotNames.isMediaObserver("media", "/external"));
        assertTrue(ScreenshotNames.isMediaObserver("media", "/external/images"));
        assertFalse(ScreenshotNames.isMediaObserver("media", "/external/video/media"));
    }
    @Test public void supportsTraditionalChineseScreenshotNames() {
        assertTrue(ScreenshotNames.isScreenshot("Pictures/\u622a\u5716/1.png"));
        assertTrue(ScreenshotNames.isScreenshot("\u64f7\u53d6\u756b\u9762_1.png"));
    }
}
