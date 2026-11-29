package com.whoiswei.bushinailong.hook;

import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public final class CaptureApiTest {
    static class Args { long[] getNativeExcludeLayers() { return new long[0]; } }
    static class LayerArgs extends Args {}
    static class LegacyArgs {}
    static class PublicFacade { void capture(String params) {} }
    static class Internal {
        int captureLayers(LayerArgs args) { return 0; }
        int captureDisplayInternal(Args args, Object callback) { return 0; }
    }
    static class Legacy { int captureLayers(LegacyArgs args) { return 0; } }
    static class WrongShape { int captureLayers(String unrelated) { return 0; } }

    @Test public void android17FacadeDoesNotMaskInternalImplementation() {
        CaptureApi api = CaptureApi.find(Map.<String, Class<?>>of(
                "android.window.ScreenCapture", PublicFacade.class,
                "android.window.ScreenCaptureInternal", Internal.class,
                "android.window.ScreenCaptureInternal$CaptureArgs", Args.class)::get);
        assertNotNull(api);
        assertEquals(Internal.class, api.owner);
        assertTrue(api.hasExcludeGetter());
        assertTrue(api.hasEntry("captureDisplayInternal"));
    }

    @Test public void olderScreenCaptureStillWorks() {
        CaptureApi api = CaptureApi.find(Map.<String, Class<?>>of(
                "android.window.ScreenCapture", Internal.class,
                "android.window.ScreenCapture$CaptureArgs", Args.class)::get);
        assertNotNull(api);
        assertTrue(api.hasExcludeGetter());
    }

    @Test public void rejectsUnrelatedCaptureOverloadAndFallsBackToAndroid12() {
        CaptureApi api = CaptureApi.find(Map.<String, Class<?>>of(
                "android.window.ScreenCaptureInternal", WrongShape.class,
                "android.window.ScreenCaptureInternal$CaptureArgs", Args.class,
                "android.view.SurfaceControl", Legacy.class,
                "android.view.SurfaceControl$CaptureArgs", LegacyArgs.class)::get);
        assertNotNull(api);
        assertEquals(Legacy.class, api.owner);
        assertFalse(api.hasExcludeGetter());
    }

    @Test public void unsupportedFacadeCannotClaimCaptureCoverage() {
        assertNull(CaptureApi.find(Map.<String, Class<?>>of(
                "android.window.ScreenCapture", PublicFacade.class)::get));
    }
}
