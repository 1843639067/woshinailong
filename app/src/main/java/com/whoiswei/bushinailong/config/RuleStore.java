package com.whoiswei.bushinailong.config;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.HashMap;
import java.util.Map;

public final class RuleStore {
    public static final String AUTHORITY = "com.whoiswei.bushinailong.rules";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY + "/rules");
    private static final Object PUBLICATION_LOCK = new Object();
    private final Context context;
    private final SharedPreferences prefs;
    private final SharedPreferences captureVersions;

    public RuleStore(Context context) {
        this.context = context.getApplicationContext();
        RuleMigration.importIfPresent(this.context);
        prefs = this.context.getSharedPreferences("rules", Context.MODE_PRIVATE);
        captureVersions = this.context.getSharedPreferences("super_capture_versions", Context.MODE_PRIVATE);
    }

    public Rule get(String pkg) {
        return Rule.fromBits(prefs.getInt(pkg, 0));
    }

    // All rule stores and the image provider live in the same module process.
    public static Object publicationLock() { return PUBLICATION_LOCK; }
    public long captureRevision(String pkg) { return captureVersions.getLong(pkg, 0); }

    public Map<String, Rule> all() {
        Map<String, Rule> result = new HashMap<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (entry.getValue() instanceof Integer bits) {
                Rule rule = Rule.fromBits(bits);
                if (rule.enabled()) result.put(entry.getKey(), rule);
            }
        }
        return result;
    }

    public boolean save(String pkg, Rule rule) {
        // Visibility is directional: QUERY_ALL_PACKAGES in this manager does not let
        // a target app resolve this provider. A URI read grant creates that relationship.
        // Grant on disable too, so a running client can still read the new NONE rule.
        makeVisibleTo(pkg);
        synchronized (PUBLICATION_LOCK) {
            int nextBits = rule.enabled() ? rule.bits() : 0;
            Rule previous = get(pkg);
            if (previous.bits() != nextBits && (previous.superCapture || rule.superCapture)) {
                long revision = captureRevision(pkg);
                // Persist invalidation first: even a later rule-save failure cannot revive an old capture.
                if (revision == Long.MAX_VALUE || !captureVersions.edit().putLong(pkg, revision + 1).commit()) return false;
            }
            // Keep explicit zeroes so reopening the manager republishes disabled rules too.
            if (!prefs.edit().putInt(pkg, nextBits).commit()) return false;
        }
        // Never call the framework publisher while holding the publication/rule lock.
        RemoteRules.requestSync(context);
        context.getContentResolver().notifyChange(URI, null);
        return true;
    }

    public SharedPreferences runtime() {
        return context.getSharedPreferences("runtime", Context.MODE_PRIVATE);
    }

    public void restoreVisibility() {
        for (String pkg : prefs.getAll().keySet()) {
            makeVisibleTo(pkg);
        }
        RemoteRules.requestSync(context);
    }

    private boolean makeVisibleTo(String pkg) {
        try {
            context.grantUriPermission(pkg, URI, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return true;
        } catch (RuntimeException error) {
            android.util.Log.w("Isolation", "Could not make rules visible to " + pkg, error);
            return false;
        }
    }
}
