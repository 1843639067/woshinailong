package com.whoiswei.bushinailong.probe;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import java.lang.reflect.Field;
import java.util.Map;

/** Disposable focus fixture. It never enters or reads user text. */
public class FocusProbeActivity extends Activity {
    TrackingEditor editor;
    boolean windowFocused;
    boolean topResumed;
    int lostWindowFocus;
    int lostTopResumed;
    int paused;
    int stopped;
    int captureCallbacks;
    boolean observerFocused;
    int lostObserverFocus;
    private ScreenCaptureCallback captureCallback;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        editor = new TrackingEditor(this);
        editor.setText("BushiNailong focus regression fixture");
        editor.setTextSize(20);
        editor.setPadding(40, 80, 40, 40);
        setContentView(editor);
        editor.requestFocus();
        editor.getViewTreeObserver().addOnWindowFocusChangeListener(new TreeFocusListener(this));
        if (Build.VERSION.SDK_INT >= 34) {
            captureCallback = () -> {
                captureCallbacks++;
                Log.i("BushiNailongFocusProbe", "screenCaptured uptime=" + SystemClock.uptimeMillis());
            };
            registerScreenCaptureCallback(getMainExecutor(), captureCallback);
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        windowFocused = focused;
        if (!focused) lostWindowFocus++;
        Log.i("BushiNailongFocusProbe", "windowFocus=" + focused + " uptime=" + SystemClock.uptimeMillis());
    }

    @Override public void onTopResumedActivityChanged(boolean resumed) {
        super.onTopResumedActivityChanged(resumed);
        topResumed = resumed;
        if (!resumed) lostTopResumed++;
        Log.i("BushiNailongFocusProbe", "topResumed=" + resumed + " uptime=" + SystemClock.uptimeMillis());
    }

    @Override public void onPause() {
        super.onPause();
        paused++;
        Log.i("BushiNailongFocusProbe", "pause uptime=" + SystemClock.uptimeMillis());
    }

    @Override public void onStop() {
        super.onStop();
        stopped++;
        Log.i("BushiNailongFocusProbe", "stop uptime=" + SystemClock.uptimeMillis());
    }

    @Override public void onDestroy() {
        if (Build.VERSION.SDK_INT >= 34 && captureCallback != null) {
            unregisterScreenCaptureCallback(captureCallback);
        }
        super.onDestroy();
    }

    static boolean realWindowFocus(View view) {
        Object attach = field(view, "mAttachInfo");
        return attach != null && Boolean.TRUE.equals(field(attach, "mHasWindowFocus"));
    }

    boolean realWindowFocus() { return realWindowFocus(getWindow().getDecorView()); }

    boolean realTopResumedActivity() {
        try {
            Class<?> type = Class.forName("android.app.ActivityThread");
            Object thread = type.getMethod("currentActivityThread").invoke(null);
            Object record = ((Map<?, ?>) field(thread, "mActivities")).get(field(this, "mToken"));
            if (record == null) throw new IllegalStateException("Activity has no framework record");
            return Boolean.TRUE.equals(field(record, "isTopResumedActivity"));
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Cannot read real framework top-resumed state", error);
        }
    }

    private static Object field(Object receiver, String name) {
        for (Class<?> type = receiver.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(receiver);
            } catch (NoSuchFieldException ignored) {
                // The state can belong to an inherited framework implementation.
            } catch (IllegalAccessException error) {
                throw new IllegalStateException("Cannot read " + name, error);
            }
        }
        throw new IllegalStateException("Missing framework field " + name);
    }

    static final class TrackingEditor extends EditText {
        boolean callbackFocused;
        boolean dispatchFocused;
        int lostCallbacks;
        int lostDispatches;

        TrackingEditor(android.content.Context context) { super(context); }

        @Override public boolean hasWindowFocus() { return super.hasWindowFocus(); }

        @Override public void onWindowFocusChanged(boolean focused) {
            callbackFocused = focused;
            if (!focused) lostCallbacks++;
            super.onWindowFocusChanged(focused);
        }

        @Override public void dispatchWindowFocusChanged(boolean focused) {
            dispatchFocused = focused;
            if (!focused) lostDispatches++;
            super.dispatchWindowFocusChanged(focused);
        }
    }

    private static final class TreeFocusListener implements ViewTreeObserver.OnWindowFocusChangeListener {
        private final FocusProbeActivity activity;
        TreeFocusListener(FocusProbeActivity activity) { this.activity = activity; }
        @Override public void onWindowFocusChanged(boolean focused) {
            activity.observerFocused = focused;
            if (!focused) activity.lostObserverFocus++;
        }
    }
}
