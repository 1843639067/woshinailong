package com.whoiswei.bushinailong.hook;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Map;
import java.util.Properties;

/** Runs against the OLD installed APK before upgrade. Uses no Xposed API of its own. */
final class UpgradeBackup {
    private UpgradeBackup() {}
    static void export(Instrumentation instrumentation) {
        Bundle result = new Bundle();
        try {
            Context context = instrumentation.getTargetContext();
            int source = (int) context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode();
            if (source < 1 || source >= 6) throw new IllegalStateException("Backup requires the legacy APK");
            Class<?> status = context.getClassLoader().loadClass("com.whoiswei.bushinailong.ui.ModuleStatus");
            if (!Boolean.TRUE.equals(status.getMethod("active").invoke(null))) {
                throw new IllegalStateException("Enable the old module's own-app scope before backing up redirected preferences");
            }
            Map<String, ?> rules = context.getSharedPreferences("rules", Context.MODE_PRIVATE).getAll();
            Properties data = new Properties();
            data.setProperty("format", "1");
            data.setProperty("package", context.getPackageName());
            data.setProperty("source", Integer.toString(source));
            data.setProperty("target", "6");
            data.setProperty("count", Integer.toString(rules.size()));
            for (Map.Entry<String, ?> entry : rules.entrySet()) {
                if (!(entry.getValue() instanceof Integer bits) || bits < 0 || bits > 63) {
                    throw new IllegalStateException("Invalid existing rule");
                }
                data.setProperty("rule." + entry.getKey(), entry.getValue().toString());
            }
            AtomicFile backup = new AtomicFile(new File(context.getNoBackupFilesDir(), "rules-upgrade-v6.properties"));
            FileOutputStream stream = backup.startWrite();
            try { data.store(stream, "BushiNailong legacy rules upgrade"); backup.finishWrite(stream); }
            catch (Throwable error) { backup.failWrite(stream); throw error; }
            result.putString("migration_backup", "ok");
            result.putInt("migration_count", rules.size());
            instrumentation.finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("migration_backup", "failed");
            result.putString("stream", error.toString());
            instrumentation.finish(Activity.RESULT_CANCELED, result);
        }
    }
}
