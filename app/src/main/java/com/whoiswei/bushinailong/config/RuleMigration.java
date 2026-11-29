package com.whoiswei.bushinailong.config;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.util.Map;
import java.util.Properties;
import com.whoiswei.bushinailong.BuildConfig;

public final class RuleMigration {
    private static volatile boolean failed;
    private RuleMigration() {}
    public static boolean failed() { return failed; }

    public static synchronized void importIfPresent(Context context) {
        SharedPreferences receipt = context.getSharedPreferences("modern_migration", Context.MODE_PRIVATE);
        if (receipt.getBoolean("imported_v6", false)) return;
        File backup = new File(context.getNoBackupFilesDir(), "rules-upgrade-v6.properties");
        if (!backup.isFile()) return;
        try {
            if (backup.length() > 1048576) throw new IllegalArgumentException("Oversized upgrade backup");
            Properties data = new Properties();
            try (FileInputStream input = new FileInputStream(backup)) { data.load(input); }
            Map<String, Integer> rules = UpgradeRules.decode(data, BuildConfig.APPLICATION_ID, 6);
            SharedPreferences.Editor editor = context.getSharedPreferences("rules", Context.MODE_PRIVATE).edit().clear();
            rules.forEach(editor::putInt);
            if (!editor.commit() || !receipt.edit().putBoolean("imported_v6", true).putInt("count", rules.size()).commit()) {
                throw new IllegalStateException("Could not persist upgraded rules");
            }
            failed = false;
            Log.i("BushiNailong", "Imported " + rules.size() + " legacy rules into private storage");
        } catch (Exception error) {
            failed = true;
            Log.e("BushiNailong", "Legacy rule import failed; backup retained", error);
        }
    }
}
