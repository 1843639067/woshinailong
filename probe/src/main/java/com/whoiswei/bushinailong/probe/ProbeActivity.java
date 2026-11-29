package com.whoiswei.bushinailong.probe;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class ProbeActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView counters;
    private ScreenCaptureCallback callback;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            var prefs = ProbeApplication.stats(ProbeActivity.this);
            counters.setText("Dynamic notifications: " + prefs.getInt("dynamic_capture", 0)
                    + "\nManifest notifications: " + prefs.getInt("manifest_capture", 0)
                    + "\nSystem capture callbacks: " + prefs.getInt("system_capture", 0)
                    + "\nPhoto events: " + prefs.getInt("observer_photo", 0)
                    + "\nScreenshot events: " + prefs.getInt("observer_capture", 0));
            handler.postDelayed(this, 500);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(40, 80, 40, 40);
        page.setBackgroundColor(0xfff4f6f5);
        TextView title = new TextView(this);
        title.setText("BushiNailong Probe");
        title.setTextSize(24);
        title.setTextColor(0xff193d32);
        page.addView(title);
        counters = new TextView(this);
        counters.setTextSize(16);
        counters.setPadding(0, 32, 0, 0);
        counters.setTextColor(0xff24292d);
        page.addView(counters);
        setContentView(page);
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            callback = () -> ProbeApplication.increment(this, "system_capture");
            registerScreenCaptureCallback(getMainExecutor(), callback);
        }
        handler.post(refresh);
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (callback != null && android.os.Build.VERSION.SDK_INT >= 34) unregisterScreenCaptureCallback(callback);
        super.onDestroy();
    }
}
