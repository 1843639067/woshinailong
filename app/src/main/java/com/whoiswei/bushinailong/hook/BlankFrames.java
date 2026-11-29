package com.whoiswei.bushinailong.hook;

import android.graphics.Canvas;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import com.whoiswei.bushinailong.config.Rule;
import java.util.function.Supplier;

final class BlankFrames {
    private static final Handler WORKER = worker();
    private final Supplier<Rule> rule;
    private final ImageReader sink;
    private volatile Surface surface;
    private boolean closed;
    private int failures;

    private static Handler worker() {
        HandlerThread thread = new HandlerThread("IsolationBlankFrames");
        thread.start();
        return new Handler(thread.getLooper());
    }

    BlankFrames(Surface surface, Supplier<Rule> rule, ImageReader sink) {
        this.surface = surface;
        this.rule = rule;
        this.sink = sink;
        sink.setOnImageAvailableListener(reader -> {
            try (Image ignored = reader.acquireLatestImage()) {
                // Drain the private display so it stays active; never forward its buffers.
            } catch (RuntimeException error) { HookTools.logOnce("drain private display", error); }
        }, WORKER);
        WORKER.post(frame);
    }

    Surface getSurface() { return surface; }

    void setSurface(Surface next) {
        surface = next;
        WORKER.post(() -> failures = 0);
    }

    void close() {
        WORKER.post(() -> {
            closed = true;
            surface = null;
            WORKER.removeCallbacks(frame);
            sink.close();
        });
    }

    private final Runnable frame = new Runnable() {
        @Override public void run() {
            if (closed) return;
            Surface target = surface;
            if (target != null && target.isValid()) {
                Canvas canvas = null;
                try {
                    try { canvas = target.lockHardwareCanvas(); }
                    catch (RuntimeException unavailable) { canvas = target.lockCanvas(null); }
                    canvas.drawColor(rule.get().color());
                    failures = 0;
                } catch (Throwable error) {
                    if (++failures == 1) HookTools.logOnce("blank frame producer", error);
                } finally {
                    if (canvas != null) {
                        try { target.unlockCanvasAndPost(canvas); }
                        catch (Throwable error) { HookTools.logOnce("publish blank frame", error); }
                    }
                }
            }
            // A disconnected mirror is never restored, including after a rule is disabled.
            WORKER.postDelayed(this, failures > 5 ? 1000 : 67);
        }
    };
}
