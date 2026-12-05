package com.whoiswei.bushinailong.hook;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure-Java policy for small-window, multi-window, visibility, input and task state spoofing. */
final class ForegroundStatePolicy {
    static final int WINDOWING_MODE_UNDEFINED = 0;
    static final int WINDOWING_MODE_FULLSCREEN = 1;
    static final int ALWAYS_ON_TOP_ON = 1;
    static final int ALWAYS_ON_TOP_OFF = 2;
    static final int VIEW_VISIBLE = 0;
    static final int FLAG_WINDOW_IS_OBSCURED = 0x1;
    static final int FLAG_WINDOW_IS_PARTIALLY_OBSCURED = 0x2;
    static final int OBSCURED_FLAGS = FLAG_WINDOW_IS_OBSCURED | FLAG_WINDOW_IS_PARTIALLY_OBSCURED;
    static final int WINDOW_ID_FOCUS_LOST = 2;
    static final int PROCESS_STATE_TOP = 2;

    private static final Pattern WINDOWING_MODE_TOKEN =
            Pattern.compile("\\b(mWindowingMode|windowingMode)=([A-Za-z0-9_.-]+)");
    private static final Pattern ALWAYS_ON_TOP_TOKEN =
            Pattern.compile("\\bmAlwaysOnTop=(on|true)\\b");
    private static final Pattern OEM_EXTRA_MODE_TOKEN =
            Pattern.compile(",\\s*extraMode=(?:oplus-magic-windows|magic-window|freeform|miui-freeform|hw-freeform)\\b");

    private ForegroundStatePolicy() {}

    static boolean isNonFullscreenWindowingMode(int mode) {
        return mode > WINDOWING_MODE_FULLSCREEN;
    }

    static int sanitizeWindowingMode(int mode) {
        return isNonFullscreenWindowingMode(mode) ? WINDOWING_MODE_FULLSCREEN : mode;
    }

    static String sanitizeConfigurationText(String text) {
        if (text == null || text.isEmpty()) return text;
        String current = text;
        Matcher modeMatcher = WINDOWING_MODE_TOKEN.matcher(current);
        StringBuffer replaced = null;
        while (modeMatcher.find()) {
            String value = modeMatcher.group(2);
            if ("fullscreen".equals(value) || "undefined".equals(value)) continue;
            if (replaced == null) replaced = new StringBuffer(current.length());
            modeMatcher.appendReplacement(replaced, Matcher.quoteReplacement(modeMatcher.group(1) + "=fullscreen"));
        }
        if (replaced != null) {
            modeMatcher.appendTail(replaced);
            current = replaced.toString();
        }
        Matcher aotMatcher = ALWAYS_ON_TOP_TOKEN.matcher(current);
        if (aotMatcher.find()) {
            StringBuffer aotReplaced = new StringBuffer(current.length());
            do {
                String replacement = "on".equals(aotMatcher.group(1)) ? "mAlwaysOnTop=off" : "mAlwaysOnTop=false";
                aotMatcher.appendReplacement(aotReplaced, replacement);
            } while (aotMatcher.find());
            aotMatcher.appendTail(aotReplaced);
            current = aotReplaced.toString();
        }
        Matcher extraMatcher = OEM_EXTRA_MODE_TOKEN.matcher(current);
        if (extraMatcher.find()) {
            current = extraMatcher.replaceAll("");
        }
        return current;
    }

    static int spoofWindowVisibility(boolean attached, boolean ownChainVisible, boolean hostAlive,
                                     boolean detaching, int realVisibility) {
        return attached && ownChainVisible && hostAlive && !detaching ? VIEW_VISIBLE : realVisibility;
    }

    static boolean spoofVisibilityAggregated(boolean attached, boolean ownChainVisible,
                                             boolean hostAlive, boolean detaching, boolean realVisible) {
        return (attached && ownChainVisible && hostAlive && !detaching) || realVisible;
    }

    static boolean spoofResumed(boolean finishing, boolean destroyed, boolean decorAttached, int decorVisibility) {
        return !finishing && !destroyed && decorAttached && decorVisibility == VIEW_VISIBLE;
    }

    static boolean hasObscuredFlags(int flags) {
        return (flags & OBSCURED_FLAGS) != 0;
    }

    static int clearObscuredFlags(int flags) {
        return flags & ~OBSCURED_FLAGS;
    }

    static boolean hasOutOfTrustedIds(int[] outOfTrustedStateListenerIds) {
        return outOfTrustedStateListenerIds != null && outOfTrustedStateListenerIds.length > 0;
    }

    static boolean shouldDropWindowIdMessage(int what, boolean frameworkObserver) {
        return what == WINDOW_ID_FOCUS_LOST && !frameworkObserver;
    }

    static boolean matchesAppProcess(int infoPid, int infoUid, int myPid, int myUid) {
        return infoPid == myPid || (myUid > 0 && infoUid == myUid);
    }

    static boolean matchesAppTask(String appPkg, int myUid, String topPkg, String basePkg, int taskUid) {
        if (appPkg != null && !appPkg.isEmpty() && (appPkg.equals(topPkg) || appPkg.equals(basePkg))) return true;
        return myUid > 0 && taskUid == myUid;
    }

    static int resolveTaskUid(Object effectiveUid, Object uid) {
        if (effectiveUid instanceof Integer v && v > 0) return v;
        if (uid instanceof Integer v && v > 0) return v;
        return -1;
    }

    static boolean isHookableQueryMethod(Method method, Class<?> expectedReturnType) {
        int modifiers = method.getModifiers();
        return method.getReturnType() == expectedReturnType
                && !Modifier.isStatic(modifiers)
                && !Modifier.isAbstract(modifiers)
                && !Modifier.isNative(modifiers)
                && !method.isBridge()
                && !method.isSynthetic();
    }

    static boolean isHookableCallbackMethod(Method method) {
        int modifiers = method.getModifiers();
        return method.getReturnType() == void.class
                && !Modifier.isStatic(modifiers)
                && !Modifier.isAbstract(modifiers)
                && !Modifier.isNative(modifiers)
                && !method.isBridge()
                && !method.isSynthetic();
    }

    /** Unwrap a Proxy receiver to its InvocationHandler class when checking framework ownership. */
    static Class<?> effectiveReceiverClass(Object receiver) {
        if (receiver == null) return null;
        Class<?> type = receiver.getClass();
        if (!Proxy.isProxyClass(type)) return type;
        try {
            InvocationHandler handler = Proxy.getInvocationHandler(receiver);
            if (handler == null) return type;
            Class<?> handlerType = handler.getClass();
            int depth = 0;
            while (Proxy.isProxyClass(handlerType) && depth++ < 4) {
                Object inner = Proxy.getInvocationHandler(handler);
                if (!(inner instanceof InvocationHandler next) || inner == handler) break;
                handler = next;
                handlerType = handler.getClass();
            }
            return handlerType;
        } catch (Throwable ignored) {
            return type;
        }
    }

    static boolean isHookableInvocationHandlerMethod(Method method) {
        int modifiers = method.getModifiers();
        return !Modifier.isStatic(modifiers)
                && !Modifier.isAbstract(modifiers)
                && !Modifier.isNative(modifiers)
                && !method.isBridge();
    }

    static boolean isDelegatingWindowCallback(boolean isWindowCallback, boolean isActivity, boolean isDialog) {
        return isWindowCallback && !isActivity && !isDialog;
    }

    /** Collect concrete classes and all implemented/inherited interfaces, skipping Proxy classes. */
    static List<Class<?>> collectHierarchy(Class<?> start) {
        Set<Class<?>> result = new LinkedHashSet<>();
        if (start == null || Proxy.isProxyClass(start)) return new ArrayList<>();
        Deque<Class<?>> interfaces = new ArrayDeque<>();
        for (Class<?> current = start; current != null && current != Object.class; current = current.getSuperclass()) {
            if (Proxy.isProxyClass(current)) continue;
            if (result.add(current)) {
                for (Class<?> iface : current.getInterfaces()) interfaces.add(iface);
            }
        }
        while (!interfaces.isEmpty()) {
            Class<?> iface = interfaces.poll();
            if (iface == null || Proxy.isProxyClass(iface) || !result.add(iface)) continue;
            for (Class<?> parent : iface.getInterfaces()) interfaces.add(parent);
        }
        return new ArrayList<>(result);
    }
}
