package com.whoiswei.bushinailong.probe;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import java.util.Collection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

@SuppressWarnings("deprecation")
public final class ProbeApplication extends Application {
    public static final String PACKAGE = "com.whoiswei.bushinailong.probe";
    private static ContentObserver observer;

    @Override protected void attachBaseContext(Context base) {
        SharedPreferences inputs = base.getSharedPreferences("inputs", MODE_PRIVATE);
        if (inputs.contains("photo")) {
            try (Cursor cursor = base.getContentResolver().query(MediaStore.Images.Media.getContentUri("external_primary"),
                    new String[] {"_id"}, "_id IN (?,?)", ids(inputs), null)) {
                stats(base).edit().putInt("attach_id_count", cursor == null ? -1 : cursor.getCount()).commit();
            } catch (RuntimeException error) {
                stats(base).edit().putString("attach_error", error.toString()).commit();
            }
        }
        super.attachBaseContext(base);
        stats(base).edit().putBoolean("application_attached", true).commit();
    }

    @Override public void onCreate() {
        super.onCreate();
        IntentFilter filter = new IntentFilter();
        for (String action : new String[] {PACKAGE + ".SCREENSHOT_TAKEN", PACKAGE + ".NORMAL_EVENT",
                "com.oplus.intent.action.SCREEN_SHOT", "com.oppo.intent.action.SCREEN_SHOT",
                "miui.intent.action.SCREENSHOT", "com.oplus.screenshot.intent.PREVIEW"}) filter.addAction(action);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { record(context, "dynamic", intent); }
        };
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        else registerReceiver(receiver, filter);
        IntentFilter local = new IntentFilter(PACKAGE + ".NORMAL_EVENT");
        local.addAction("ScreenshotComplete");
        local.addAction("action_orderdetail_screenshot");
        local.addAction("com.taobao.pink.feedback.action.screenshot");
        LocalBroadcastManager.getInstance(this).registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { record(context, "local", intent); }
        }, local);
        installObserver(this);
    }

    public static synchronized void record(Context context, String kind, Intent intent) {
        String suffix = intent.getAction() != null && intent.getAction().endsWith("NORMAL_EVENT") ? "normal" : "capture";
        increment(context, kind + "_" + suffix);
    }

    public static synchronized void increment(Context context, String key) {
        SharedPreferences stats = stats(context);
        stats.edit().putInt(key, stats.getInt(key, 0) + 1).commit();
    }

    public static SharedPreferences stats(Context context) { return context.getSharedPreferences("stats", MODE_PRIVATE); }

    public static String[] ids(SharedPreferences inputs) {
        return new String[] {Uri.parse(inputs.getString("photo", "")).getLastPathSegment(),
                Uri.parse(inputs.getString("screenshot", "")).getLastPathSegment()};
    }

    public static synchronized void installObserver(Context context) {
        SharedPreferences inputs = context.getSharedPreferences("inputs", MODE_PRIVATE);
        if (observer != null || !inputs.contains("photo")) return;
        observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean self, Uri uri, int flags) { changed(uri); }
            @Override public void onChange(boolean self, Collection<Uri> uris, int flags) {
                for (Uri uri : uris) changed(uri);
            }
            private void changed(Uri uri) {
                if (uri == null) { increment(context, "observer_unknown"); return; }
                if (uri.toString().equals(inputs.getString("photo", ""))) increment(context, "observer_photo");
                if (uri.toString().equals(inputs.getString("screenshot", ""))) increment(context, "observer_capture");
            }
        };
        context.getContentResolver().registerContentObserver(
                MediaStore.Images.Media.getContentUri("external_primary"), true, observer);
        stats(context).edit().putBoolean("observer_registered", true).commit();
    }

    public static void notifyFixtures(Context context) throws InterruptedException {
        SharedPreferences inputs = context.getSharedPreferences("inputs", MODE_PRIVATE);
        ContentResolver resolver = context.getContentResolver();
        resolver.notifyChange(java.util.List.of(Uri.parse(inputs.getString("photo", "")),
                Uri.parse(inputs.getString("screenshot", ""))), null, 0);
        settle();
    }

    public static void unknownFixture() throws InterruptedException {
        if (observer == null) throw new IllegalStateException("Probe observer not registered");
        observer.dispatchChange(false);
        settle();
    }

    private static void settle() throws InterruptedException {
        CountDownLatch settled = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).postDelayed(settled::countDown, 800);
        if (!settled.await(3, TimeUnit.SECONDS)) throw new IllegalStateException("Probe main thread did not settle");
    }

    public static void localFixtures(Context context) {
        LocalBroadcastManager local = LocalBroadcastManager.getInstance(context);
        for (String action : new String[] {"ScreenshotComplete", "action_orderdetail_screenshot",
                "com.taobao.pink.feedback.action.screenshot", PACKAGE + ".NORMAL_EVENT"}) {
            local.sendBroadcastSync(new Intent(action));
        }
    }
}
