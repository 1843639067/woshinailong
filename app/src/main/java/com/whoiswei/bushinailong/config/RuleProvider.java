package com.whoiswei.bushinailong.config;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import java.util.Map;

public final class RuleProvider extends ContentProvider {
    private RuleStore store;
    private int ownerUid;

    @Override public boolean onCreate() {
        if (getContext() == null) return false;
        store = new RuleStore(getContext());
        ownerUid = getContext().getApplicationInfo().uid;
        store.restoreVisibility();
        return true;
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (RuleMigration.failed() && ("all".equals(method) || "get".equals(method))) {
            throw new IllegalStateException("Rule migration failed; refusing to return empty defaults");
        }
        int caller = Binder.getCallingUid();
        String[] packages = getContext().getPackageManager().getPackagesForUid(caller);
        Bundle result = new Bundle();
        if ("all".equals(method)) {
            if (!CallerPolicy.isPrivileged(caller, ownerUid)) {
                throw new SecurityException("Only the owner or system can read all rules");
            }
            Bundle rules = new Bundle();
            for (Map.Entry<String, Rule> entry : store.all().entrySet()) {
                rules.putInt(entry.getKey(), entry.getValue().bits());
            }
            result.putBundle("rules", rules);
            return result;
        }
        if ("get".equals(method) || "report".equals(method)) {
            if (!CallerPolicy.canRead(caller, ownerUid, arg, packages)) {
                throw new SecurityException("Cannot access another package's rule");
            }
            if ("get".equals(method)) {
                result.putInt("bits", store.get(arg).bits());
            } else {
                // Reports contain capability identifiers, never arbitrary caller-supplied text.
                int code = extras == null ? 0 : RuntimeState.sanitize(extras.getInt("code"));
                store.runtime().edit().putLong(arg + ".time", System.currentTimeMillis())
                        .putInt(arg + ".boot", android.provider.Settings.Global.getInt(
                                getContext().getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1))
                        .putInt(arg + ".code", code)
                        .putInt(arg + ".version", extras == null ? 0 : extras.getInt("version"))
                        .apply();
            }
            return result;
        }
        throw new UnsupportedOperationException(method);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        throw new UnsupportedOperationException("Use authenticated call");
    }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new SecurityException("Rules are owner-managed");
    }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new SecurityException("Rules are owner-managed");
    }
    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new SecurityException("Rules are owner-managed");
    }
}
