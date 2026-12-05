package com.whoiswei.bushinailong.hook;

import java.util.function.BiPredicate;

/** App overrides see spoofed foreground state; calls into framework superclasses retain real events. */
final class FocusDispatchScope implements AutoCloseable {
    enum Kind {
        WINDOW,
        WINDOW_CALLBACK,
        TOP_RESUMED,
        MULTI_WINDOW,
        PIP,
        WINDOW_VISIBILITY,
        VISIBILITY_AGGREGATED
    }

    private static final ThreadLocal<FocusDispatchScope> CURRENT = new ThreadLocal<>();
    private final FocusDispatchScope parent;
    private final Object receiver;
    private final Kind kind;
    private final int actualValue;
    private final boolean delegating;

    private FocusDispatchScope(Object receiver, Kind kind, int actualValue, boolean delegating) {
        parent = CURRENT.get();
        this.receiver = receiver;
        this.kind = kind;
        this.actualValue = actualValue;
        this.delegating = delegating;
        CURRENT.set(this);
    }

    static FocusDispatchScope enter(Object receiver, Kind kind, boolean actual) {
        return new FocusDispatchScope(receiver, kind, actual ? 1 : 0, false);
    }

    static FocusDispatchScope enter(Object receiver, Kind kind, boolean actual, boolean delegating) {
        return new FocusDispatchScope(receiver, kind, actual ? 1 : 0, delegating);
    }

    static FocusDispatchScope enterInt(Object receiver, Kind kind, int actual) {
        return new FocusDispatchScope(receiver, kind, actual, false);
    }

    static boolean actual(Object receiver, Kind kind, boolean fallback) {
        return actual(receiver, kind, fallback, null);
    }

    static boolean actual(Object receiver, Kind kind, boolean fallback, BiPredicate<Object, Object> related) {
        return actualInt(receiver, kind, fallback ? 1 : 0, related) != 0;
    }

    static int actualInt(Object receiver, Kind kind, int fallback) {
        return actualInt(receiver, kind, fallback, null);
    }

    static int actualInt(Object receiver, Kind kind, int fallback, BiPredicate<Object, Object> related) {
        boolean canInheritDelegation = (kind == Kind.WINDOW_CALLBACK);
        for (FocusDispatchScope scope = CURRENT.get(); scope != null; scope = scope.parent) {
            if (scope.kind != kind) continue;
            if (scope.receiver == receiver) return scope.actualValue;
            if (canInheritDelegation) {
                if (scope.delegating) return scope.actualValue;
                canInheritDelegation = false;
            }
            if (related != null && related.test(scope.receiver, receiver)) return scope.actualValue;
        }
        return fallback;
    }

    @Override public void close() {
        if (CURRENT.get() != this) throw new IllegalStateException("Focus callback scopes closed out of order");
        if (parent == null) CURRENT.remove();
        else CURRENT.set(parent);
    }
}
