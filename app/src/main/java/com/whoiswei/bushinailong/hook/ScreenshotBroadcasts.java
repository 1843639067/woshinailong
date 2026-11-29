package com.whoiswei.bushinailong.hook;

import android.content.BroadcastReceiver;
import android.content.Intent;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;
import com.whoiswei.bushinailong.config.Rule;

final class ScreenshotBroadcasts {
    private ScreenshotBroadcasts() {}

    static boolean install(RuleClient client, ClassLoader loader, MediaIsolation media) {
        String dispatcher = "android.app.LoadedApk$ReceiverDispatcher";
        String argsClass = dispatcher + "$Args";
        boolean dynamic = HookTools.methods(argsClass, loader, "getRunnable", chain -> {
            Object result = chain.proceed();
            if (!(result instanceof Runnable original)) return result;
            Object pending = chain.getThisObject();
            return guarded(original, client::rule,
                    () -> isScreenshot(HookTools.field(pending, "mCurIntent"), media),
                    () -> finish(pending));
        });
        if (!dynamic) {
            dynamic = HookTools.methods(argsClass, loader, "run", chain -> {
                if (!client.rule().hideCapture
                        || !isScreenshot(HookTools.field(chain.getThisObject(), "mCurIntent"), media)) {
                    return chain.proceed();
                }
                finish(chain.getThisObject());
                return null;
            });
        }
        boolean manifest = HookTools.methods("android.app.ActivityThread", loader, "handleReceiver", chain -> {
            Object pending = chain.getArg(0);
            if (!client.rule().hideCapture || !isScreenshot(HookTools.field(pending, "intent"), media)) {
                return chain.proceed();
            }
            finish(pending);
            return null;
        });
        HookTools.deoptimizeMethods(dispatcher, loader, "performReceive");
        HookTools.deoptimizeMethods("android.app.ActivityThread$H", loader, "handleMessage");
        boolean local = installLocal(client, loader, media);
        HookTools.log("Screenshot broadcast hooks: dynamic=" + dynamic + " manifest=" + manifest + " local=" + local);
        return dynamic && manifest && local;
    }

    private static boolean installLocal(RuleClient client, ClassLoader loader, MediaIsolation media) {
        boolean success = true;
        for (String name : new String[] {"androidx.localbroadcastmanager.content.LocalBroadcastManager",
                "android.support.v4.content.LocalBroadcastManager"}) {
            Class<?> type = Reflect.findClassIfExists(name, loader);
            if (type == null) continue;
            boolean enqueue = HookTools.methods(type, "sendBroadcast", chain ->
                    client.rule().hideCapture && isScreenshot(chain.getArg(0), media) ? false : chain.proceed());
            boolean sync = HookTools.methods(type, "sendBroadcastSync", chain ->
                    client.rule().hideCapture && isScreenshot(chain.getArg(0), media) ? null : chain.proceed());
            boolean delivery = HookTools.methods(type, "executePendingBroadcasts", chain -> {
                if (client.rule().hideCapture) {
                    Object manager = chain.getThisObject();
                    Object lock = HookTools.field(manager, "mReceivers");
                    Object pending = HookTools.field(manager, "mPendingBroadcasts");
                    if (lock == null || !(pending instanceof List<?> list)) {
                        throw new IllegalStateException("Unknown local screenshot broadcast queue");
                    }
                    synchronized (lock) {
                        dropBlocked(list, record -> isScreenshot(HookTools.field(record, "intent"), media));
                    }
                }
                return chain.proceed();
            });
            HookTools.deoptimizeMethods(name, loader, "sendBroadcastSync");
            HookTools.deoptimizeMethods(name + "$1", loader, "handleMessage");
            success &= enqueue && sync && delivery;
        }
        return success;
    }

    static <T> void dropBlocked(List<T> pending, Predicate<T> blocked) { pending.removeIf(blocked); }

    static Runnable guarded(Runnable original, Supplier<Rule> rule, Supplier<Boolean> screenshot,
                            Runnable finish) {
        return () -> {
            if (rule.get().hideCapture && screenshot.get()) finish.run();
            else original.run();
        };
    }

    private static boolean isScreenshot(Object value, MediaIsolation media) {
        if (!(value instanceof Intent intent)) return false;
        return ScreenshotEvents.isNotification(intent.getAction())
                || ScreenshotEvents.carriesNewImage(intent.getAction())
                && media.isScreenshot(intent.getData());
    }

    private static void finish(Object value) {
        if (!(value instanceof BroadcastReceiver.PendingResult pending)) {
            throw new IllegalStateException("Unknown screenshot broadcast pending result");
        }
        pending.finish();
    }
}
