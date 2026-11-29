package com.whoiswei.bushinailong.hook;

import android.app.Activity;
import android.app.Instrumentation;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;

public final class IsolationInstrumentation extends Instrumentation {
    private boolean migrationBackup;
    private String probeControl;
    private Bundle arguments;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        migrationBackup = arguments != null && "true".equals(arguments.getString("migrationBackup"));
        this.arguments = arguments;
        probeControl = arguments == null ? null : arguments.getString("probeControl");
        start();
    }

    @Override public void onStart() {
        if (migrationBackup) { UpgradeBackup.export(this); return; }
        if (probeControl != null) { ProbeControl.run(this, probeControl, arguments); return; }
        Bundle result = new Bundle();
        try {
            if (arguments != null && "true".equals(arguments.getString("screenshotFocusLayout"))) {
                ScreenshotFocusLayoutRegression.run(result);
                finish(Activity.RESULT_OK, result);
                return;
            }
            filterKeepsPositionsConsistent();
            filterHandlesEmptyResults();
            filterPreservesUnchangedCursor();
            mediaPredicateProtectsProjectionAggregationAndLimit();
            MediaProviderRegression.run(getTargetContext(), result);
            deviceDeliveryMethodsExist();
            CaptureApi api = CaptureApi.find(name -> {
                try { return Class.forName(name); }
                catch (ClassNotFoundException missing) { return null; }
            });
            check(api != null, "device capture API detected");
            check(api.hasEntry("captureLayers"), "device layer capture entry");
            if (android.os.Build.VERSION.SDK_INT >= 37) {
                check(api.owner.getName().equals("android.window.ScreenCaptureInternal"),
                        "Android 17 internal implementation selected");
                check(api.hasExcludeGetter(), "device exclusion getter");
                check(api.hasEntry("captureDisplayInternal"), "device display submission entry");
            }
            result.putString("stream", "3 Android cursor tests, SQLite and owned MediaProvider regression tests,"
                    + " device delivery methods and capture API checks passed\n"
                    + "captureOwner=" + api.owner.getName() + "\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void mediaPredicateProtectsProjectionAggregationAndLimit() {
        try (SQLiteDatabase database = SQLiteDatabase.create(null)) {
            database.execSQL("CREATE TABLE files (_id INTEGER, _display_name TEXT, relative_path TEXT)");
            Object[][] rows = {
                    {1, "camera.jpg", "DCIM/Camera/"},
                    {2, "Screenshot_1.png", "Pictures/"},
                    {3, "receipt.jpg", null},
                    {4, "screenXshot-camera.jpg", "DCIM/Camera/"},
                    {5, "1.png", "Pictures/Screenshots/"},
                    {6, "SCREEN-SHOT_1.png", "Pictures/"},
                    {7, "\u622a\u5716_1.png", "Pictures/"}
            };
            for (Object[] row : rows) database.execSQL("INSERT INTO files VALUES (?, ?, ?)", row);
            String predicate = MediaSelection.excludeScreenshots(null);
            try (Cursor cursor = database.rawQuery("SELECT _id FROM files WHERE " + predicate, null)) {
                check(cursor.getCount() == 3, "ID-only projection hides screenshot rows");
                check(cursor.getColumnCount() == 1, "caller projection unchanged");
            }
            try (Cursor cursor = database.rawQuery("SELECT COUNT(*) FROM files WHERE " + predicate, null)) {
                check(cursor.moveToFirst() && cursor.getInt(0) == 3, "aggregation excludes screenshots");
            }
            try (Cursor cursor = database.rawQuery("SELECT _id FROM files WHERE " + predicate
                    + " ORDER BY _id DESC LIMIT 1", null)) {
                check(cursor.moveToFirst() && cursor.getInt(0) == 4, "filter precedes LIMIT");
            }
            try (Cursor cursor = database.rawQuery("SELECT _id FROM files WHERE "
                    + MediaSelection.excludeScreenshots("_id = ? OR _id = ?"), new String[] {"1", "2"})) {
                check(cursor.getCount() == 1, "caller OR cannot escape exclusion");
            }
        }
    }

    private void deviceDeliveryMethodsExist() throws Exception {
        Class<?> args = Class.forName("android.app.LoadedApk$ReceiverDispatcher$Args");
        check(Runnable.class.isAssignableFrom(Reflect.exactMethod(args, "getRunnable").getReturnType()),
                "dynamic broadcast runnable entry");
        Class<?> thread = Class.forName("android.app.ActivityThread");
        check(Reflect.exactMethod(thread, "handleReceiver",
                Class.forName("android.app.ActivityThread$ReceiverData")) != null, "manifest delivery entry");
        Class<?> transport = Class.forName("android.database.ContentObserver$Transport");
        check(Reflect.exactMethod(transport, "onChangeEtc", boolean.class,
                android.net.Uri[].class, int.class, int.class) != null, "existing observer delivery entry");
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            check(Reflect.exactMethod(Class.forName("android.app.ScreenCaptureCallbackHandler$ScreenCaptureObserver"),
                    "onScreenCaptured") != null, "system screenshot callback entry");
        }
    }

    private void filterKeepsPositionsConsistent() {
        MatrixCursor source = new MatrixCursor(new String[] {"_display_name", "_data"});
        source.addRow(new Object[] {"camera.jpg", "/DCIM/camera.jpg"});
        source.addRow(new Object[] {"Screenshot_1.png", "/Pictures/Screenshots/1.png"});
        source.addRow(new Object[] {"receipt.jpg", "/Pictures/receipts/1.jpg"});
        try (Cursor cursor = ScreenshotCursor.filter(source)) {
            check(cursor.getCount() == 2, "visible count");
            check(cursor.isBeforeFirst(), "before first");
            check(cursor.moveToFirst() && cursor.getPosition() == 0, "first position");
            check("camera.jpg".equals(cursor.getString(0)), "first value");
            check(cursor.moveToNext() && cursor.isLast(), "last position");
            check("receipt.jpg".equals(cursor.getString(0)), "skip screenshot row");
            check(!cursor.moveToNext() && cursor.isAfterLast(), "after last");
            check(cursor.moveToPrevious() && cursor.getPosition() == 1, "back from after last");
            check(cursor.move(-1) && cursor.isFirst(), "relative movement");
            check(!cursor.moveToPrevious() && cursor.getPosition() == -1, "before first again");
        }
    }

    private void filterHandlesEmptyResults() {
        MatrixCursor source = new MatrixCursor(new String[] {"_display_name"});
        source.addRow(new Object[] {"Screenshot_1.png"});
        try (Cursor cursor = ScreenshotCursor.filter(source)) {
            check(cursor.getCount() == 0, "all screenshot rows removed");
            check(!cursor.moveToFirst(), "empty first");
            check(cursor.isBeforeFirst() && cursor.isAfterLast(), "empty boundaries");
            check(!cursor.moveToLast(), "empty last");
        }
    }

    private void filterPreservesUnchangedCursor() {
        MatrixCursor source = new MatrixCursor(new String[] {"_display_name"});
        source.addRow(new Object[] {"camera.jpg"});
        source.moveToFirst();
        try (Cursor cursor = ScreenshotCursor.filter(source)) {
            check(cursor == source && cursor.getPosition() == 0, "unchanged cursor and position");
        }
        MatrixCursor unknown = new MatrixCursor(new String[] {"name"});
        unknown.addRow(new Object[] {"Screenshot_1.png"});
        try (Cursor cursor = ScreenshotCursor.filter(unknown)) {
            check(cursor == unknown && cursor.getCount() == 1, "unknown schema unchanged");
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
