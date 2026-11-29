package com.whoiswei.bushinailong.ui;

import com.whoiswei.bushinailong.config.RemoteRules;

public final class ModuleStatus {
    private ModuleStatus() {}
    public static boolean active() { return RemoteRules.connected(); }
}
