package com.whoiswei.bushinailong.hook;

/** App overrides see focus; their calls into framework superclasses retain the real event. */
final class FocusDispatchScope implements AutoCloseable {
    enum Kind { WINDOW, TOP_RESUMED }

    private static final ThreadLocal<FocusDispatchScope> CURRENT = new ThreadLocal<>();
    private final FocusDispatchScope parent;
    private final Object receiver;
    private final Kind kind;
    private final boolean actual;

    private FocusDispatchScope(Object receiver, Kind kind, boolean actual) {
        parent = CURRENT.get();
        this.receiver = receiver;
        this.kind = kind;
        this.actual = actual;
        CURRENT.set(this);
    }

    static FocusDispatchScope enter(Object receiver, Kind kind, boolean actual) {
        return new FocusDispatchScope(receiver, kind, actual);
    }

    static boolean actual(Object receiver, Kind kind, boolean fallback) {
        for (FocusDispatchScope scope = CURRENT.get(); scope != null; scope = scope.parent) {
            if (scope.receiver == receiver && scope.kind == kind) return scope.actual;
        }
        return fallback;
    }

    @Override public void close() {
        if (CURRENT.get() != this) throw new IllegalStateException("Focus callback scopes closed out of order");
        if (parent == null) CURRENT.remove();
        else CURRENT.set(parent);
    }
}
