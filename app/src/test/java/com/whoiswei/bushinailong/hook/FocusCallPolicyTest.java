package com.whoiswei.bushinailong.hook;

import org.junit.Test;
import static org.junit.Assert.*;

public class FocusCallPolicyTest {
    private static StackTraceElement frame(String owner, String method) {
        return new StackTraceElement(owner, method, "Fixture.java", 1);
    }

    @Test public void directApplicationQueryIsVisibleToApp() {
        assertTrue(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("com.whoiswei.bushinailong.hook.FocusIsolation", "applicationQuery"),
                frame("android.view.View", "hasWindowFocus"),
                frame("com.whoiswei.bushinailong.probe.FocusRegression", "run")
        }));
    }

    @Test public void inputMethodManagerQueryKeepsRealFocus() {
        assertFalse(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.view.View", "hasWindowFocus"),
                frame("android.view.inputmethod.InputMethodManager", "checkFocusNoStartInput")
        }));
    }

    @Test public void customQueryOverrideDoesNotHideItsEngineCaller() {
        assertFalse(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.view.View", "hasWindowFocus"),
                frame("example.CustomEditor", "hasWindowFocus"),
                frame("android.view.inputmethod.InputMethodManager", "startInputInner"),
                frame("example.Activity", "onWindowFocusChanged")
        }));
    }

    @Test public void appCallbackQueryDoesNotInheritViewRootsIdentity() {
        assertTrue(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.view.View", "hasWindowFocus"),
                frame("example.Editor", "onWindowFocusChanged"),
                frame("android.view.ViewRootImpl", "dispatchFocusEvent")
        }));
    }

    @Test public void reflectionAndHookTrampolinesAreTransparent() {
        assertEquals("example.Activity", FocusCallPolicy.caller(new StackTraceElement[] {
                frame("java.lang.Thread", "getStackTrace"),
                frame("LSPHooker_7", "hasWindowFocus"),
                frame("org.lsposed.lspd.nativebridge.HookBridge", "invokeOriginalMethod"),
                frame("io.github.libxposed.api.XposedInterface", "proceed"),
                frame("java.lang.reflect.Method", "invoke"),
                frame("jdk.internal.reflect.DirectMethodHandleAccessor", "invoke"),
                frame("example.Activity", "poll")
        }));
    }

    @Test public void androidxAndChromeAreNotBootFrameworkPrefixes() {
        assertTrue(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("androidx.compose.ui.platform.AndroidComposeView", "updateWindowInfo")
        }));
        assertTrue(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("com.android.chrome.Tab", "isFocused")
        }));
    }

    @Test public void moduleProbePackageIsNotMistakenForModuleImplementation() {
        assertEquals("com.whoiswei.bushinailong.probe.FocusProbeActivity",
                FocusCallPolicy.caller(new StackTraceElement[] {
                        frame("com.whoiswei.bushinailong.probe.FocusProbeActivity", "checkFocus")
                }));
    }

    @Test public void frameworkCallbackCallerKeepsRealFocus() {
        assertFalse(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("com.android.internal.policy.DecorView", "onWindowFocusChanged")
        }));
    }

    @Test public void missingCallerDoesNotSpoofEngineState() {
        assertFalse(FocusCallPolicy.applicationQuery(new StackTraceElement[0]));
        assertNull(FocusCallPolicy.caller(new StackTraceElement[] {
                frame("android.view.View", "hasWindowFocus")
        }));
    }

    @Test public void vendorClassIdentityIsAvailableForRuntimeLoaderCheck() {
        assertEquals("miui.view.inputmethod.VendorController", FocusCallPolicy.caller(new StackTraceElement[] {
                frame("example.Editor", "hasWindowFocus"),
                frame("miui.view.inputmethod.VendorController", "checkFocus")
        }));
    }

    @Test public void androidVmStackHelperIsTransparent() {
        assertTrue(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("dalvik.system.VMStack", "getThreadStackTrace"),
                frame("java.lang.Thread", "getStackTrace"),
                frame("android.view.View", "hasWindowFocus"),
                frame("example.Activity", "poll")
        }));
    }

    @Test public void protectedRuntimeChainIsTransparentWithoutGuessingItsName() {
        assertEquals("example.Activity", FocusCallPolicy.caller(new StackTraceElement[] {
                frame("dalvik.system.VMStack", "getThreadStackTrace"),
                frame("n", "proceed"),
                frame("android.content.DraesBliesshDraing", "hasWindowFocus"),
                frame("example.Editor", "hasWindowFocus"),
                frame("example.Activity", "poll")
        }, (owner, method) -> "n".equals(owner) && "proceed".equals(method)));
    }

    @Test public void runtimeBridgeRuleDoesNotHideAnApplicationMethod() {
        assertEquals("n", FocusCallPolicy.caller(new StackTraceElement[] {
                frame("n", "pollFocus")
        }, (owner, method) -> "n".equals(owner) && "proceed".equals(method)));
    }

    @Test public void webViewIsAppVisibleForFocusAndVisibilityButNotWindowConfig() {
        StackTraceElement[] focusStack = new StackTraceElement[] {
                frame("android.view.View", "hasWindowFocus"),
                frame("android.webkit.WebView", "onWindowFocusChanged")
        };
        assertTrue(FocusCallPolicy.applicationQuery(focusStack));
        assertTrue(FocusCallPolicy.applicationQuery(focusStack, "hasWindowFocus", true));
        assertTrue(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.view.View", "getWindowVisibility"),
                frame("android.webkit.WebView", "onWindowVisibilityChanged")
        }, "getWindowVisibility", true));
        assertFalse(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.app.WindowConfiguration", "getWindowingMode"),
                frame("android.webkit.WebView", "measure")
        }, "getWindowingMode", false));
        assertTrue(FocusCallPolicy.isAppFocusBoundary("android.webkit.WebView"));
        assertFalse(FocusCallPolicy.isAppFocusBoundary("android.view.View"));
        assertFalse(FocusCallPolicy.isAppFocusBoundary("android.view.inputmethod.InputMethodManager"));
    }

    @Test public void chromiumWebViewCallersAreAppVisibleWhileImeStaysReal() {
        assertTrue(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.view.View", "hasWindowFocus"),
                frame("org.chromium.android_webview.AwContents", "hasWindowFocus")
        }, "hasWindowFocus", true));
        assertTrue(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.view.View", "getWindowVisibility"),
                frame("com.android.webview.chromium.WebViewChromium", "onWindowVisibilityChanged")
        }, "getWindowVisibility", true));
        assertFalse(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.view.View", "getWindowVisibility"),
                frame("android.view.inputmethod.InputMethodManager", "startInputInner")
        }, "getWindowVisibility", true));
    }

    @Test public void parameterizedMethodNameAndInvokeFramesAreTransparent() {
        assertEquals("com.ad.sdk.Checker", FocusCallPolicy.caller(new StackTraceElement[] {
                frame("java.lang.Thread", "getStackTrace"),
                frame("com.whoiswei.bushinailong.hook.FocusIsolation", "applicationCaller"),
                frame("LSPHooker_9", "getWindowingMode"),
                frame("android.app.WindowConfiguration", "getWindowingMode"),
                frame("java.lang.invoke.MethodHandle", "invokeWithArguments"),
                frame("java.lang.invoke.LambdaForm$MH", "invoke"),
                frame("com.ad.sdk.Checker", "isFreeform")
        }, "getWindowingMode", (owner, method) -> false));
        assertFalse(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.app.WindowConfiguration", "getWindowingMode"),
                frame("com.android.internal.policy.DecorView", "updateColorViews")
        }, "getWindowingMode", false));
    }

    @Test public void toStringSkipsStringFormatBridgesForAppAndPreservesFramework() {
        assertTrue(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.app.WindowConfiguration", "toString"),
                frame("java.lang.String", "valueOf"),
                frame("java.lang.StringBuilder", "append"),
                frame("android.content.res.Configuration", "toString"),
                frame("java.lang.String", "valueOf"),
                frame("java.lang.StringBuilder", "append"),
                frame("com.ad.sdk.Detector", "checkConfig")
        }, "toString", false));
        assertFalse(FocusCallPolicy.applicationQuery(new StackTraceElement[] {
                frame("android.app.WindowConfiguration", "toString"),
                frame("java.lang.String", "valueOf"),
                frame("java.lang.StringBuilder", "append"),
                frame("android.content.res.Configuration", "toString"),
                frame("java.lang.String", "valueOf"),
                frame("java.lang.StringBuilder", "append"),
                frame("android.app.ActivityThread", "handleConfigurationChanged")
        }, "toString", false));
    }
}
