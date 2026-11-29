package com.whoiswei.bushinailong.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.FileNotFoundException;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

/** Self-contained test entry: creates owned one-pixel images without gallery read permission. */
@SuppressWarnings("deprecation")
public final class ProbeInstrumentation extends Instrumentation {
    private Bundle arguments;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args == null ? new Bundle() : args;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            if ("click".equals(arguments.getString("uiControl"))
                    || "setText".equals(arguments.getString("uiControl"))) {
                UiControl.run(this, arguments, result);
            } else if ("true".equals(arguments.getString("screenshotFocusRegression"))) {
                ScreenshotFocusRegression.run(this, "true".equals(arguments.getString("assertNoLoss")),
                        Integer.parseInt(arguments.getString("cycles", "1")),
                        Integer.parseInt(arguments.getString("windowingMode", "1")),
                        "true".equals(arguments.getString("withPeer")),
                        "true".equals(arguments.getString("peerFocused")),
                        Integer.parseInt(arguments.getString("externalWaitSeconds", "0")),
                        arguments.getString("focusSetup", "touch"),
                        arguments.getString("screenshotEntry", "sysrq"), result);
            } else if ("true".equals(arguments.getString("imeFocusRegression"))) {
                ImeFocusRegression.run(this, "true".equals(arguments.getString("expectForeground")),
                        Integer.parseInt(arguments.getString("observationSeconds", "20")), result);
            } else if ("true".equals(arguments.getString("focusRegression"))) {
                FocusRegression.run(this, "true".equals(arguments.getString("expectForeground")), result);
            } else if ("true".equals(arguments.getString("cleanup"))) {
                cleanup(context);
                result.putString("stream", "Owned one-pixel probe images removed\n");
            } else {
                fixtures(context);
                boolean hidden = "true".equals(arguments.getString("expectHidden"));
                int expected = hidden ? 1 : 2;
                ContentResolver resolver = context.getContentResolver();
                SharedPreferences inputs = context.getSharedPreferences("inputs", Context.MODE_PRIVATE);
                Uri images = MediaStore.Images.Media.getContentUri("external_primary");
                String[] ids = ProbeApplication.ids(inputs);
                String selection = "_id IN (?,?)";
                int resolverCount;
                try (Cursor cursor = resolver.query(images, new String[] {"_id"}, selection, ids, null)) {
                    resolverCount = cursor.getCount();
                    check(cursor.getColumnCount() == 1, "ID projection unchanged");
                    result.putInt("resolver_id_count", resolverCount);
                }
                Bundle query = new Bundle();
                query.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
                query.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, ids);
                try (Cursor cursor = resolver.query(images, new String[] {"_id"}, query, null)) {
                    result.putInt("bundle_id_count", cursor.getCount());
                    check(cursor.getCount() == expected, "Bundle query");
                    check(selection.equals(query.getString(ContentResolver.QUERY_ARG_SQL_SELECTION)), "input Bundle unchanged");
                }
                try (ContentProviderClient provider = resolver.acquireContentProviderClient(images);
                     Cursor cursor = provider.query(images, new String[] {"_id"}, selection, ids, null)) {
                    result.putInt("provider_id_count", cursor.getCount());
                    check(cursor.getCount() == expected, "ContentProviderClient query");
                }
                try (Cursor cursor = resolver.query(MediaStore.Files.getContentUri("external_primary"),
                        new String[] {"_id"}, selection, ids, null)) {
                    result.putInt("files_id_count", cursor.getCount());
                    check(cursor.getCount() == expected, "MediaStore.Files query");
                }
                Uri qualified = images.buildUpon().authority("0@media").build();
                try (Cursor cursor = resolver.query(qualified, new String[] {"_id"}, selection, ids, null)) {
                    check(cursor.getCount() == expected, "user-qualified MediaStore authority");
                }
                Uri doubled = images.buildUpon().encodedPath("/external_primary//images/media").build();
                try (Cursor cursor = resolver.query(doubled, new String[] {"_id"}, selection, ids, null)) {
                    check(cursor.getCount() == expected, "URI path normalization cannot bypass filtering");
                }
                Uri screenshot = Uri.parse(inputs.getString("screenshot", ""));
                Uri photo = Uri.parse(inputs.getString("photo", ""));
                try (Cursor cursor = resolver.query(screenshot, new String[] {"_id"}, null, null, null)) {
                    result.putInt("direct_item_count", cursor.getCount());
                    check(cursor.getCount() == (hidden ? 0 : 1), "direct screenshot query");
                }
                boolean readable = readable(resolver, screenshot, "r");
                result.putBoolean("screenshot_readable", readable);
                check(readable != hidden, "direct screenshot read");
                check(readable(resolver, photo, "r"), "ordinary photo remains readable");
                check(readable(resolver, screenshot, "rw") != hidden, "read-write mode cannot bypass read gate");
                try (ContentProviderClient provider = resolver.acquireContentProviderClient(screenshot)) {
                    boolean providerReadable;
                    try (ParcelFileDescriptor ignored = provider.openFile(screenshot, "r", null)) { providerReadable = true; }
                    catch (FileNotFoundException blocked) { providerReadable = false; }
                    result.putBoolean("provider_screenshot_readable", providerReadable);
                    check(providerReadable != hidden, "ContentProviderClient direct read");
                }
                check(resolverCount == expected, "resolver ID-only query");
                localBroadcasts(context, hidden, result);
                runOnMainSync(() -> ProbeApplication.installObserver(context));
                result.putString("stream", "Owned MediaStore probe passed; expectHidden=" + hidden + "\n");
            }
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void localBroadcasts(Context context, boolean hidden, Bundle result) {
        LocalBroadcastManager manager = LocalBroadcastManager.getInstance(context);
        AtomicInteger captures = new AtomicInteger();
        AtomicInteger ordinary = new AtomicInteger();
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if ("ScreenshotComplete".equals(intent.getAction())) captures.incrementAndGet();
                else ordinary.incrementAndGet();
            }
        };
        IntentFilter filter = new IntentFilter("ScreenshotComplete");
        filter.addAction(ProbeApplication.PACKAGE + ".NORMAL_EVENT");
        manager.registerReceiver(receiver, filter);
        try {
            manager.sendBroadcastSync(new Intent("ScreenshotComplete"));
            manager.sendBroadcastSync(new Intent(ProbeApplication.PACKAGE + ".NORMAL_EVENT"));
            check(captures.get() == (hidden ? 0 : 1), "synchronous local screenshot event");
            check(ordinary.get() == 1, "ordinary synchronous local event retained");
            boolean queued = manager.sendBroadcast(new Intent("ScreenshotComplete"));
            manager.sendBroadcastSync(new Intent(ProbeApplication.PACKAGE + ".NORMAL_EVENT"));
            check(queued != hidden && captures.get() == (hidden ? 0 : 2), "asynchronous local screenshot event");
            check(ordinary.get() == 2, "ordinary local events retained");
            result.putInt("local_screenshot_callbacks", captures.get());
            result.putInt("local_normal_callbacks", ordinary.get());
        } finally { manager.unregisterReceiver(receiver); }
    }

    private static boolean readable(ContentResolver resolver, Uri uri, String mode) throws Exception {
        try (ParcelFileDescriptor ignored = resolver.openFileDescriptor(uri, mode)) { return true; }
        catch (FileNotFoundException blocked) { return false; }
    }

    private static void fixtures(Context context) throws Exception {
        SharedPreferences inputs = context.getSharedPreferences("inputs", Context.MODE_PRIVATE);
        if (inputs.contains("photo")) return;
        String nonce = Long.toString(System.currentTimeMillis());
        for (String kind : new String[] {"photo", "screenshot"}) {
            String name = ("screenshot".equals(kind) ? "Screenshot_" : "photo_") + "songgetong_probe_" + nonce + ".png";
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BushiNailongProbe/");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
            Uri uri = context.getContentResolver().insert(MediaStore.Images.Media.getContentUri("external_primary"), values);
            if (uri == null) throw new IllegalStateException("Could not create owned probe image");
            inputs.edit().putString(kind, uri.toString()).putString(kind + "_name", name).commit();
            try (OutputStream stream = context.getContentResolver().openOutputStream(uri, "w")) {
                Bitmap pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                pixel.eraseColor(0xff46a384);
                pixel.compress(Bitmap.CompressFormat.PNG, 100, stream);
                pixel.recycle();
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            context.getContentResolver().update(uri, values, null, null);
        }
    }

    private static void cleanup(Context context) {
        SharedPreferences inputs = context.getSharedPreferences("inputs", Context.MODE_PRIVATE);
        for (String kind : new String[] {"photo", "screenshot"}) {
            if (!inputs.contains(kind)) continue;
            Uri uri = Uri.parse(inputs.getString(kind, ""));
            String name = inputs.getString(kind + "_name", "");
            if (!name.contains("songgetong_probe_")) throw new IllegalStateException("Unknown fixture ownership");
            context.getContentResolver().delete(uri, "_display_name = ?", new String[] {name});
        }
        inputs.edit().clear().commit();
    }

    private static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
