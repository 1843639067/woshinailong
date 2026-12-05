package com.whoiswei.bushinailong.hook;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import com.whoiswei.bushinailong.config.Rule;
import com.whoiswei.bushinailong.config.RuleStore;
import com.whoiswei.bushinailong.config.RuleSnapshot;
import com.whoiswei.bushinailong.config.RuleSourcePolicy;
import com.whoiswei.bushinailong.BuildConfig;
import android.content.SharedPreferences;

final class RuleClient {
    private volatile Context context;
    private final String pkg;
    private final boolean system;
    private final Handler handler;
    private volatile Map<String, Rule> rules = Collections.emptyMap();
    private boolean observing;
    private Runnable listener = () -> {};
    private int reportCode = -1;
    private int sentCode = -1;
    private volatile boolean loaded;
    private SharedPreferences snapshot;
    private final SharedPreferences.OnSharedPreferenceChangeListener snapshotListener;
    private boolean loggedSnapshot;
    private long nextReportAttempt;
    private boolean started;
    private boolean providerWasRead;

    RuleClient(Context context, String pkg, boolean system) {
        if (context != null) attachContext(context);
        this.pkg = pkg;
        this.system = system;
        HandlerThread worker = new HandlerThread("IsolationRules");
        worker.start();
        handler = new Handler(worker.getLooper());
        snapshotListener = (preferences, key) -> handler.post(this::refresh);
    }

    RuleClient(String pkg) { this(null, pkg, false); }

    Context context() { return context; }
    String packageName() { return pkg; }

    void attachContext(Context value) {
        // Application.attach supplies the framework ContextImpl, before app overrides can run.
        context = value;
    }

    Rule rule() { return rule(pkg); }
    Rule rule(String name) { return rules.getOrDefault(name, Rule.NONE); }
    boolean hasPrivacyRules() {
        for (Rule rule : rules.values()) if (rule.privacy) return true;
        return false;
    }

    boolean hasFocusProtectionRules() {
        for (Rule rule : rules.values()) if (ScreenshotFocusPolicy.protects(rule)) return true;
        return false;
    }

    void loadInitial() {
        refresh();
    }

    synchronized void start(Runnable listener) {
        this.listener = listener;
        if (started) return;
        started = true;
        handler.post(poll);
    }

    void report(int code) {
        handler.post(() -> {
            reportCode = code;
            sendReport();
        });
    }

    private void sendReport() {
        // Hook installation alone does not prove this process can read its configuration.
        Context app = context;
        if (app == null || !loaded || reportCode < 0 || sentCode == reportCode) return;
        long now = SystemClock.elapsedRealtime();
        if (now < nextReportAttempt) return;
        try {
            Bundle extras = new Bundle();
            extras.putInt("code", reportCode);
            extras.putInt("version", BuildConfig.VERSION_CODE);
            app.getContentResolver().call(RuleStore.URI, "report", pkg, extras);
            sentCode = reportCode;
            nextReportAttempt = 0;
        } catch (Throwable error) {
            nextReportAttempt = now + 30000;
            HookTools.logOnce("runtime report", error);
        }
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            refresh();
            // Polling also covers providers not yet available during system_server boot.
            handler.postDelayed(this, 2000);
        }
    };

    private synchronized void refresh() {
        try {
            // Avoid invoking ContentResolver before ActivityManager exists during boot.
            if (system && Reflect.callStaticMethod(
                    Reflect.findClass("android.os.ServiceManager", null),
                    "checkService", "activity") == null) return;
            Map<String, Rule> next = new HashMap<>();
            Rule local = system ? null : readSnapshot();
            boolean viaProvider = false;
            Context app = context;
            if (app != null) {
                try {
                    Bundle result = app.getContentResolver().call(
                            RuleStore.URI, system ? "all" : "get", system ? null : pkg, null);
                    if (result == null) throw new IllegalStateException("Rule provider returned no data");
                    if (system) {
                        Bundle values = result.getBundle("rules");
                        if (values == null) throw new IllegalStateException("Missing rules bundle");
                        for (String name : values.keySet()) next.put(name, Rule.fromBits(values.getInt(name)));
                    } else {
                        if (!result.containsKey("bits")) throw new IllegalStateException("Missing rule bits");
                        next.put(pkg, RuleSourcePolicy.select(
                                Rule.fromBits(result.getInt("bits")), local, rule(), providerWasRead));
                    }
                    viaProvider = true;
                    providerWasRead = true;
                } catch (RuntimeException error) {
                    if (system) throw error;
                    Rule fallback = RuleSourcePolicy.select(null, local, loaded ? rule() : null, providerWasRead);
                    if (fallback == null) throw error;
                    next.put(pkg, fallback);
                    HookTools.logOnce("rule provider unavailable; retaining last known configuration", error);
                }
            } else if (local != null) next.put(pkg, local);
            else return;
            boolean changed = !same(rules, next);
            rules = Collections.unmodifiableMap(next);
            loaded = true;
            if (viaProvider && !observing) {
                try {
                    app.getContentResolver().registerContentObserver(RuleStore.URI, true,
                            new ContentObserver(handler) {
                                @Override public void onChange(boolean selfChange) { refresh(); }
                            });
                    observing = true;
                } catch (Throwable error) { HookTools.logOnce("rule observer", error); }
            }
            if (changed) listener.run();
            sendReport();
        } catch (Throwable error) {
            // Keep the last known rule through a transient provider failure.
            HookTools.logOnce("read rules", error);
        }
    }

    private Rule readSnapshot() {
        try {
            if (snapshot == null) {
                snapshot = HookTools.api().getRemotePreferences(RuleSnapshot.fileName(pkg));
                snapshot.registerOnSharedPreferenceChangeListener(snapshotListener);
            }
            Rule value = RuleSnapshot.read(snapshot.getAll());
            if (!loggedSnapshot) {
                HookTools.log("Isolation: rules loaded via modern remote preferences pkg=" + pkg
                        + " version=" + BuildConfig.VERSION_CODE);
                loggedSnapshot = true;
            }
            return value;
        } catch (Throwable error) {
            // A missing snapshot is normal before the manager has published this app.
            // The UID-authenticated Provider remains the fallback if remote publication is pending.
            return null;
        }
    }

    private static boolean same(Map<String, Rule> a, Map<String, Rule> b) {
        if (!a.keySet().equals(b.keySet())) return false;
        for (String name : a.keySet()) if (a.get(name).bits() != b.get(name).bits()) return false;
        return true;
    }
}
