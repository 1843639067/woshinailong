package com.whoiswei.bushinailong;

import android.app.Application;
import com.whoiswei.bushinailong.config.RemoteRules;
import com.whoiswei.bushinailong.config.RuleMigration;

public final class IsolationApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        RuleMigration.importIfPresent(this);
        RemoteRules.initialize(this);
    }
}
