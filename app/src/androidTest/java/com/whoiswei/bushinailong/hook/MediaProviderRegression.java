package com.whoiswei.bushinailong.hook;

import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Exercise the shipped predicate on real, owned MediaStore rows without gallery read permission. */
final class MediaProviderRegression {
    private record Fixture(Uri uri, String name, boolean screenshot) {}
    private MediaProviderRegression() {}

    static void run(Context context, Bundle result) throws Exception {
        ContentResolver resolver = context.getContentResolver();
        Uri images = MediaStore.Images.Media.getContentUri("external_primary");
        List<Fixture> fixtures = new ArrayList<>();
        String nonce = Long.toString(System.currentTimeMillis());
        String folder = "Pictures/BushiNailongProviderTest/" + nonce + "/";
        try {
            create(resolver, images, fixtures, "photo_" + nonce + ".png", folder, false);
            create(resolver, images, fixtures, "Screenshot_" + nonce + ".png", folder, true);
            create(resolver, images, fixtures, "folder_only_" + nonce + ".png", folder + "Screenshots/", true);
            create(resolver, images, fixtures, "screenXshot_photo_" + nonce + ".png", folder, false);
            create(resolver, images, fixtures, "\u622a\u5716_" + nonce + ".png", folder, true);
            String[] ids = fixtures.stream().map(value -> value.uri().getLastPathSegment()).toArray(String[]::new);
            String scoped = "_id IN (" + String.join(",", java.util.Collections.nCopies(ids.length, "?")) + ")";
            check(count(resolver, images, scoped, ids) == 5, "owned control count");
            String filtered = MediaSelection.excludeScreenshots(scoped);
            check(count(resolver, images, filtered, ids) == 2, "real provider ID-only predicate");
            try (ContentProviderClient client = resolver.acquireContentProviderClient(images);
                 Cursor cursor = client.query(images, new String[] {"_id"}, filtered, ids, null)) {
                check(cursor != null && cursor.getCount() == 2, "real client predicate");
            }
            check(count(resolver, MediaStore.Files.getContentUri("external_primary"), filtered, ids) == 2,
                    "real files-table predicate");
            for (Fixture fixture : fixtures) {
                check(count(resolver, fixture.uri(), MediaSelection.excludeScreenshots(null), null)
                        == (fixture.screenshot() ? 0 : 1), "real direct-item predicate");
            }
            Bundle query = new Bundle();
            query.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, filtered);
            query.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, ids);
            query.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "_id DESC");
            query.putInt(ContentResolver.QUERY_ARG_LIMIT, 1);
            try (Cursor cursor = resolver.query(images, new String[] {"_id"}, query, null)) {
                check(cursor != null && cursor.getCount() == 1 && cursor.moveToFirst()
                        && cursor.getString(0).equals(ids[3]), "real provider filter before LIMIT");
            }
            String nested = filtered;
            for (int i = 0; i < 3; i++) nested = MediaSelection.excludeScreenshots(nested);
            check(count(resolver, images, nested, ids) == 2, "nested wrapper predicates accepted");
            result.putInt("media_provider_control_rows", 5);
            result.putInt("media_provider_filtered_rows", 2);
            result.putString("media_provider_aggregation", aggregation(resolver, images, scoped, filtered, ids));
        } finally {
            int removed = 0;
            for (Fixture fixture : fixtures) {
                removed += resolver.delete(fixture.uri(), "_display_name = ?", new String[] {fixture.name()});
            }
            result.putInt("media_provider_owned_rows_removed", removed);
            check(removed == fixtures.size(), "owned provider fixtures cleaned");
        }
    }

    private static String aggregation(ContentResolver resolver, Uri images, String scoped,
                                      String filtered, String[] ids) {
        try (Cursor control = resolver.query(images, new String[] {"COUNT(*) AS total"}, scoped, ids, null)) {
            check(control != null && control.moveToFirst() && control.getInt(0) == 5, "provider aggregate control");
        } catch (IllegalArgumentException error) {
            String message = error.getMessage();
            if (message != null && message.contains("Invalid column")) return "not supported by this provider";
            throw error;
        }
        try (Cursor cursor = resolver.query(images, new String[] {"COUNT(*) AS total"}, filtered, ids, null)) {
            check(cursor != null && cursor.moveToFirst() && cursor.getInt(0) == 2, "provider aggregate predicate");
        }
        return "passed";
    }

    private static int count(ContentResolver resolver, Uri uri, String selection, String[] args) {
        try (Cursor cursor = resolver.query(uri, new String[] {"_id"}, selection, args, null)) {
            check(cursor != null && cursor.getColumnCount() == 1, "provider projection unchanged");
            return cursor.getCount();
        }
    }

    private static void create(ContentResolver resolver, Uri images, List<Fixture> fixtures,
                               String name, String folder, boolean screenshot) throws Exception {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, folder);
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = resolver.insert(images, values);
        check(uri != null, "create owned provider fixture");
        fixtures.add(new Fixture(uri, name, screenshot));
        try (OutputStream output = resolver.openOutputStream(uri, "w")) {
            Bitmap pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            try {
                pixel.eraseColor(0xff31a878);
                check(pixel.compress(Bitmap.CompressFormat.PNG, 100, output), "write owned provider fixture");
            } finally { pixel.recycle(); }
        }
        values.clear();
        values.put(MediaStore.Images.Media.IS_PENDING, 0);
        resolver.update(uri, values, null, null);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
