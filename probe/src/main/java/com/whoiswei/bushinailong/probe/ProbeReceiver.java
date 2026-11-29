package com.whoiswei.bushinailong.probe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class ProbeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) { ProbeApplication.record(context, "manifest", intent); }
}
