package com.whoiswei.bushinailong.config;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/** Module-app side of the modern framework preference service. Local rules stay authoritative. */
public final class RemoteRules {
    public enum State { DISCONNECTED, SYNCING, SYNCED, FAILED, UNSUPPORTED }
    private static final Set<Runnable> LISTENERS = new CopyOnWriteArraySet<>();
    private static final AtomicLong REVISION = new AtomicLong();
    private static final Handler WORKER = worker();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ScopeRequests SCOPE_REQUESTS =
            new ScopeRequests(task -> WORKER.postDelayed(task, 60000));
    @SuppressLint("StaticFieldLeak") // Always the process-lifetime Application context.
    private static volatile Context context;
    private static volatile XposedService service;
    private static volatile State state = State.DISCONNECTED;
    private static boolean initialized;
    private RemoteRules() {}

    private static Handler worker() {
        HandlerThread thread = new HandlerThread("BushiNailongRulePublisher");
        thread.start();
        return new Handler(thread.getLooper());
    }

    public static synchronized void initialize(Context value) {
        context = value.getApplicationContext();
        if (initialized) return;
        initialized = true;
        XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
            @Override public void onServiceBind(XposedService connected) {
                WORKER.post(() -> {
                    SCOPE_REQUESTS.disconnect();
                    service = connected;
                    requestSync(context);
                });
            }
            @Override public void onServiceDied(XposedService disconnected) {
                WORKER.post(() -> {
                    if (service != disconnected) return;
                    service = null;
                    SCOPE_REQUESTS.disconnect();
                    REVISION.incrementAndGet();
                    WORKER.removeCallbacks(SYNC);
                    setState(State.DISCONNECTED);
                });
            }
        });
    }

    public static State state() { return state; }
    public static boolean connected() { return service != null && state != State.UNSUPPORTED; }
    public static void addListener(Runnable listener) { LISTENERS.add(listener); }
    public static void removeListener(Runnable listener) { LISTENERS.remove(listener); }

    public static void requestScope(String pkg, Consumer<ScopeRequests.Result> callback) {
        WORKER.post(() -> {
            XposedService current = service;
            ScopeRequests.Client client = current == null || state == State.UNSUPPORTED ? null
                    : new ScopeRequests.Client() {
                        @Override public List<String> getScope() {
                            if (current != service) throw new IllegalStateException("Framework service changed");
                            return current.getScope();
                        }
                        @Override public void request(String target, Runnable completed) {
                            if (current != service) throw new IllegalStateException("Framework service changed");
                            current.requestScope(List.of(target), new XposedService.OnScopeEventListener() {
                                @Override public void onScopeRequestApproved(List<String> approved) {
                                    WORKER.post(completed);
                                }
                                @Override public void onScopeRequestFailed(String message) {
                                    Log.w("BushiNailong", "Scope request failed: " + message);
                                    WORKER.post(completed);
                                }
                            });
                        }
                    };
            SCOPE_REQUESTS.request(pkg, client, result -> MAIN.post(() -> callback.accept(result)));
        });
    }

    public static void requestSync(Context value) {
        context = value.getApplicationContext();
        REVISION.incrementAndGet();
        setState(service == null ? State.DISCONNECTED : State.SYNCING);
        WORKER.removeCallbacks(SYNC);
        WORKER.post(SYNC);
    }

    private static void setState(State next) {
        state = next;
        for (Runnable listener : LISTENERS) {
            try { listener.run(); }
            catch (RuntimeException error) { Log.w("BushiNailong", "Rule status listener failed", error); }
        }
    }

    private static final Runnable SYNC = RemoteRules::synchronizeRules;

    private static void synchronizeRules() {
        XposedService current = service;
        Context app = context;
        if (current == null || app == null) { setState(State.DISCONNECTED); return; }
        if (RuleMigration.failed()) { setState(State.FAILED); return; }
        long revision = REVISION.get();
        try {
            if (current.getApiVersion() < 101) { setState(State.UNSUPPORTED); return; }
            setState(State.SYNCING);
            Map<String, ?> saved = app.getSharedPreferences("rules", Context.MODE_PRIVATE).getAll();
            if (!SnapshotPublication.publish(saved, (group, values) -> {
                SharedPreferences.Editor editor = current.getRemotePreferences(group).edit().clear();
                values.forEach(editor::putInt);
                return editor.commit();
            })) throw new IllegalStateException("Framework did not accept rule snapshot");
            if (current != service) return;
            if (revision != REVISION.get()) { WORKER.post(SYNC); return; }
            setState(State.SYNCED);
        } catch (RuntimeException error) {
            if (current != service) return;
            Log.w("BushiNailong", "Remote rule publication failed; local rules retained", error);
            setState(State.FAILED);
            WORKER.removeCallbacks(SYNC);
            WORKER.postDelayed(SYNC, 5000);
        }
    }
}
