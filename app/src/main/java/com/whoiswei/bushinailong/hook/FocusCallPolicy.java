package com.whoiswei.bushinailong.hook;

import java.util.function.BiPredicate;

/** Find the caller above query overrides and Xposed/reflection trampolines. */
final class FocusCallPolicy {
    private FocusCallPolicy() {}

    static boolean applicationQuery(StackTraceElement[] stack) {
        return applicationQuery(stack, "hasWindowFocus", true);
    }

    static boolean applicationQuery(StackTraceElement[] stack, String methodName, boolean allowWebView) {
        String caller = caller(stack, methodName, (owner, method) -> false);
        return caller != null && isApplicationOwner(caller, allowWebView);
    }

    static String caller(StackTraceElement[] stack) {
        return caller(stack, "hasWindowFocus", (owner, method) -> false);
    }

    static String caller(StackTraceElement[] stack, BiPredicate<String, String> runtimeBridge) {
        return caller(stack, "hasWindowFocus", runtimeBridge);
    }

    static String caller(StackTraceElement[] stack, String methodName, BiPredicate<String, String> runtimeBridge) {
        boolean stringFormat = "toString".equals(methodName);
        String chromiumJniCaller = null;
        for (StackTraceElement frame : stack) {
            String owner = frame.getClassName();
            String method = frame.getMethodName();
            if (methodName != null && methodName.equals(method)) {
                if (isChromiumWebView(owner)) chromiumJniCaller = owner;
                continue;
            }
            if (owner.startsWith("com.whoiswei.bushinailong.hook.")
                    || owner.startsWith("org.lsposed.")
                    || owner.startsWith("io.github.libxposed.")
                    || owner.startsWith("LSPHooker_")
                    || owner.startsWith("java.lang.reflect.")
                    || owner.startsWith("jdk.internal.reflect.")
                    || owner.startsWith("sun.reflect.")
                    || owner.startsWith("java.lang.invoke.")
                    || "java.lang.Thread".equals(owner) && "getStackTrace".equals(method)
                    || "dalvik.system.VMStack".equals(owner) && "getThreadStackTrace".equals(method)
                    || (stringFormat && isStringFormatBridge(owner, method))
                    || runtimeBridge.test(owner, method)) continue;
            return owner;
        }
        return chromiumJniCaller;
    }

    private static boolean isChromiumWebView(String owner) {
        return owner.startsWith("org.chromium.") || owner.startsWith("com.android.webview.");
    }

    private static boolean isStringFormatBridge(String owner, String method) {
        return ("java.lang.String".equals(owner) && "valueOf".equals(method))
                || ("java.lang.StringBuilder".equals(owner) && "append".equals(method))
                || ("java.lang.StringBuffer".equals(owner) && "append".equals(method))
                || ("java.util.Objects".equals(owner) && "toString".equals(method));
    }

    static boolean isApplicationOwner(String owner, boolean allowWebView) {
        return owner != null && ((allowWebView && webView(owner)) || !framework(owner));
    }

    static boolean webView(String owner) {
        return owner != null && owner.startsWith("android.webkit.");
    }

    static boolean isAppFocusBoundary(String className) {
        return "android.webkit.WebView".equals(className);
    }

    static boolean framework(String owner) {
        return owner.startsWith("android.") || owner.startsWith("com.android.internal.")
                || owner.startsWith("com.android.server.")
                || owner.startsWith("java.") || owner.startsWith("javax.")
                || owner.startsWith("dalvik.") || owner.startsWith("libcore.")
                || owner.startsWith("sun.");
    }
}
