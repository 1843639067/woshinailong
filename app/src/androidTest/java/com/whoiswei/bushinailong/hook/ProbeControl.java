package com.whoiswei.bushinailong.hook;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import com.whoiswei.bushinailong.config.RemoteRules;
import com.whoiswei.bushinailong.config.Rule;
import com.whoiswei.bushinailong.config.RuleSnapshot;
import com.whoiswei.bushinailong.config.RuleStore;
import io.github.libxposed.service.XposedService;

/** Same-signer test APK only: modifies and restores one disposable probe rule and scope. */
final class ProbeControl {
    private static final String PROBE = "com.whoiswei.bushinailong.probe";
    private static final String BACKUP = "probe_control_20261115_broadcast";
    private ProbeControl() {}

    static void run(Instrumentation instrumentation, String action, Bundle arguments) {
        Bundle result = new Bundle();
        try {
            Context context = instrumentation.getTargetContext();
            RuleStore store = new RuleStore(context);
            switch (action) {
                case "scope" -> {
                    XposedService service = service();
                    boolean present = service.getScope().contains(PROBE);
                    SharedPreferences backup = context.getSharedPreferences(BACKUP, Context.MODE_PRIVATE);
                    if (!backup.contains("scope_present")) backup.edit().putBoolean("scope_present", present).commit();
                    if (!present) {
                        // Android can deny a scope prompt launched by a background instrumented
                        // process. Show the same foreground manager used by the normal UI flow.
                        instrumentation.startActivitySync(new Intent(context, com.whoiswei.bushinailong.ui.MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        instrumentation.waitForIdleSync();
                        CountDownLatch completed = new CountDownLatch(1);
                        AtomicReference<String> error = new AtomicReference<>();
                        service.requestScope(List.of(PROBE), new XposedService.OnScopeEventListener() {
                            @Override public void onScopeRequestApproved(List<String> approved) {
                                if (!approved.contains(PROBE)) error.set("Probe scope not approved");
                                completed.countDown();
                            }
                            @Override public void onScopeRequestFailed(String message) {
                                error.set(message);
                                completed.countDown();
                            }
                        });
                        if (!completed.await(90, TimeUnit.SECONDS)) throw new IllegalStateException("Scope request timed out");
                        if (error.get() != null) throw new IllegalStateException(error.get());
                    }
                    result.putString("stream", "Probe scope enabled through official XposedService\n");
                }
                case "scopeStatus" -> result.putString("stream",
                        "Probe scope enabled=" + service().getScope().contains(PROBE)
                                + " moduleScope=" + service().getScope() + "\n");
                case "setRule" -> {
                    int bits = Integer.parseInt(arguments.getString("bits", "0"));
                    if (bits < 0 || bits > 63) throw new IllegalArgumentException("Invalid probe rule");
                    SharedPreferences rules = context.getSharedPreferences("rules", Context.MODE_PRIVATE);
                    SharedPreferences backup = context.getSharedPreferences(BACKUP, Context.MODE_PRIVATE);
                    if (!backup.contains("present") && !backup.edit().putBoolean("present", rules.contains(PROBE))
                            .putInt("bits", rules.getInt(PROBE, 0)).commit()) {
                        throw new IllegalStateException("Could not back up probe rule");
                    }
                    if (!store.save(PROBE, Rule.fromBits(bits))) throw new IllegalStateException("Probe rule save failed");
                    waitForSync();
                    result.putString("stream", "Probe rule bits=" + store.get(PROBE).bits()
                            + " sync=" + RemoteRules.state() + "\n");
                }
                case "ordered" -> {
                    String kind = arguments.getString("kind", "SCREENSHOT_TAKEN");
                    Intent intent = new Intent(arguments.getString("action", PROBE + "." + kind)).setPackage(PROBE);
                    CountDownLatch completed = new CountDownLatch(1);
                    long start = SystemClock.elapsedRealtime();
                    context.sendOrderedBroadcast(intent, null, new BroadcastReceiver() {
                        @Override public void onReceive(Context ignored, Intent received) { completed.countDown(); }
                    }, new Handler(Looper.getMainLooper()), 0, null, null);
                    if (!completed.await(5, TimeUnit.SECONDS)) throw new AssertionError("Ordered broadcast did not finish");
                    result.putString("stream", "Ordered broadcast completed: kind=" + kind
                            + " elapsedMs=" + (SystemClock.elapsedRealtime() - start) + "\n");
                }
                case "state", "reset", "notify", "local", "unknown" -> {
                    Bundle state = context.getContentResolver().call(
                            Uri.parse("content://" + PROBE + ".status"), action, null, null);
                    result.putString("stream", state == null ? "No probe state\n" : state.toString() + "\n");
                }
                case "restore" -> {
                    SharedPreferences backup = context.getSharedPreferences(BACKUP, Context.MODE_PRIVATE);
                    boolean scopePresent = backup.getBoolean("scope_present", false);
                    if (backup.contains("present")) {
                        boolean present = backup.getBoolean("present", false);
                        if (!store.save(PROBE, Rule.fromBits(backup.getInt("bits", 0)))) {
                            throw new IllegalStateException("Probe rule restore failed");
                        }
                        waitForSync();
                        if (!present) {
                            context.getSharedPreferences("rules", Context.MODE_PRIVATE).edit().remove(PROBE).commit();
                            service().deleteRemotePreferences(RuleSnapshot.fileName(PROBE));
                        }
                        SharedPreferences.Editor runtime = store.runtime().edit();
                        for (String key : store.runtime().getAll().keySet()) {
                            if (key.startsWith(PROBE + ".")) runtime.remove(key);
                        }
                        runtime.commit();
                    }
                    if (backup.contains("scope_present") && !scopePresent) service().removeScope(List.of(PROBE));
                    context.deleteSharedPreferences(BACKUP);
                    context.revokeUriPermission(PROBE, RuleStore.URI, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    result.putString("stream", "Disposable probe rule, scope and reports restored\n");
                }
                default -> throw new IllegalArgumentException("Unknown probe control action");
            }
            instrumentation.finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "FAILED: " + error + "\n");
            instrumentation.finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static XposedService service() throws Exception {
        // The official helper accepts one listener; do not replace RemoteRules' existing listener.
        java.lang.reflect.Field field = RemoteRules.class.getDeclaredField("service");
        field.setAccessible(true);
        long deadline = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < deadline) {
            Object value = field.get(null);
            if (value instanceof XposedService service) return service;
            Thread.sleep(50);
        }
        throw new IllegalStateException("Modern module service unavailable");
    }

    private static void waitForSync() throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + 10000;
        while (RemoteRules.state() != RemoteRules.State.SYNCED && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(50);
        }
        if (RemoteRules.state() != RemoteRules.State.SYNCED) throw new IllegalStateException("Probe snapshot not synchronized");
    }
}
