package com.whoiswei.bushinailong.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Serial scope requests; callbacks must be dispatched on the same worker. */
public final class ScopeRequests {
    public enum Result { PENDING, ALREADY_GRANTED, GRANTED, NOT_GRANTED, UNAVAILABLE, FAILED, TIMED_OUT }

    interface Client {
        List<String> getScope();
        void request(String pkg, Runnable completed);
    }

    private final Map<String, Request> pending = new HashMap<>();
    private final Consumer<Runnable> timeout;

    ScopeRequests(Consumer<Runnable> timeout) { this.timeout = timeout; }

    void request(String pkg, Client client, Consumer<Result> callback) {
        if (client == null) { callback.accept(Result.UNAVAILABLE); return; }
        Request existing = pending.get(pkg);
        if (existing != null) {
            existing.callbacks.add(callback);
            callback.accept(Result.PENDING);
            return;
        }
        try {
            if (client.getScope().contains(pkg)) { callback.accept(Result.ALREADY_GRANTED); return; }
        } catch (RuntimeException error) { callback.accept(Result.FAILED); return; }
        Request request = new Request(pkg, client, callback);
        pending.put(pkg, request);
        callback.accept(Result.PENDING);
        timeout.accept(() -> complete(request, true));
        try { client.request(pkg, () -> complete(request, false)); }
        catch (RuntimeException error) { finish(request, Result.FAILED); }
    }

    void disconnect() {
        for (Request request : new ArrayList<>(pending.values())) finish(request, Result.UNAVAILABLE);
    }

    private void complete(Request request, boolean timedOut) {
        if (pending.get(request.pkg) != request) return;
        try {
            // Re-read the granted scope, including partial approvals and lost callbacks.
            finish(request, request.client.getScope().contains(request.pkg) ? Result.GRANTED
                    : timedOut ? Result.TIMED_OUT : Result.NOT_GRANTED);
        } catch (RuntimeException error) { finish(request, Result.FAILED); }
    }

    private void finish(Request request, Result result) {
        if (pending.get(request.pkg) != request) return;
        pending.remove(request.pkg);
        List<Consumer<Result>> callbacks = new ArrayList<>(request.callbacks);
        request.callbacks.clear();
        for (Consumer<Result> callback : callbacks) callback.accept(result);
    }

    private static final class Request {
        final String pkg;
        final Client client;
        final List<Consumer<Result>> callbacks = new ArrayList<>();
        Request(String pkg, Client client, Consumer<Result> callback) {
            this.pkg = pkg;
            this.client = client;
            callbacks.add(callback);
        }
    }
}
