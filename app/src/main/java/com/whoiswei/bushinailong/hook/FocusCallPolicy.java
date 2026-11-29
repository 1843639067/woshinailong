package com.whoiswei.bushinailong.hook;

import java.util.function.BiPredicate;

/** Find the caller above query overrides and Xposed/reflection trampolines. */
final class FocusCallPolicy {
    private FocusCallPolicy() {}

    static boolean applicationQuery(StackTraceElement[] stack) {
        String caller = caller(stack);
        return caller != null && !framework(caller);
    }

    static String caller(StackTraceElement[] stack) {
        return caller(stack, (owner, method) -> false);
    }

    static String caller(StackTraceElement[] stack, BiPredicate<String, String> runtimeBridge) {
        for (StackTraceElement frame : stack) {
            String owner = frame.getClassName();
            String method = frame.getMethodName();
            if ("hasWindowFocus".equals(method)
                    || owner.startsWith("com.whoiswei.bushinailong.hook.")
                    || owner.startsWith("org.lsposed.")
                    || owner.startsWith("io.github.libxposed.")
                    || owner.startsWith("LSPHooker_")
                    || owner.startsWith("java.lang.reflect.")
                    || owner.startsWith("jdk.internal.reflect.")
                    || owner.startsWith("sun.reflect.")
                    || "java.lang.Thread".equals(owner) && "getStackTrace".equals(method)
                    || "dalvik.system.VMStack".equals(owner) && "getThreadStackTrace".equals(method)
                    || runtimeBridge.test(owner, method)) continue;
            return owner;
        }
        return null;
    }

    static boolean framework(String owner) {
        return owner.startsWith("android.") || owner.startsWith("com.android.internal.")
                || owner.startsWith("com.android.server.")
                || owner.startsWith("java.") || owner.startsWith("javax.")
                || owner.startsWith("dalvik.") || owner.startsWith("libcore.")
                || owner.startsWith("sun.");
    }
}
