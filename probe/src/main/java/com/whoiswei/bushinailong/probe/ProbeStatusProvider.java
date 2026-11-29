package com.whoiswei.bushinailong.probe;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

public final class ProbeStatusProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        int caller = Binder.getCallingUid();
        if (caller != Process.myUid() && caller != 0 && caller != 2000
                && getContext().getPackageManager().checkSignatures(caller, Process.myUid()) != PackageManager.SIGNATURE_MATCH) {
            throw new SecurityException("Disposable probe counters are restricted to the test controller");
        }
        if ("reset".equals(method)) {
            ProbeApplication.stats(getContext()).edit().putInt("dynamic_capture", 0).putInt("dynamic_normal", 0)
                    .putInt("manifest_capture", 0).putInt("manifest_normal", 0)
                    .putInt("local_capture", 0).putInt("local_normal", 0)
                    .putInt("observer_photo", 0).putInt("observer_capture", 0).putInt("observer_unknown", 0).commit();
        } else if ("notify".equals(method)) {
            try { ProbeApplication.notifyFixtures(getContext()); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IllegalStateException(error); }
        } else if ("local".equals(method)) {
            ProbeApplication.localFixtures(getContext());
        } else if ("unknown".equals(method)) {
            try { ProbeApplication.unknownFixture(); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IllegalStateException(error); }
        } else if (!"state".equals(method)) throw new UnsupportedOperationException(method);
        Bundle result = new Bundle();
        ProbeApplication.stats(getContext()).getAll().forEach((key, value) -> {
            if (value instanceof Integer number) result.putInt(key, number);
            else if (value instanceof Boolean flag) result.putBoolean(key, flag);
            else if (value instanceof String text) result.putString(key, text);
        });
        return result;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        throw new UnsupportedOperationException();
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
