package com.whoiswei.bushinailong.hook;

import android.app.ActivityManager;
import android.os.Process;
import android.os.Build;
import java.util.List;

final class BehaviorIsolation {
    private static FocusIsolation focus;
    private BehaviorIsolation() {}
    static boolean foregroundHealthy() { return focus != null && focus.healthy(); }

    static boolean install(RuleClient client, ClassLoader loader) {
        String captureObserver = "android.app.ScreenCaptureCallbackHandler$ScreenCaptureObserver";
        boolean callback = HookTools.methods(captureObserver, loader,
                "onScreenCaptured", chain -> client.rule().hideCapture ? null : chain.proceed());
        HookTools.methods(captureObserver, loader, "lambda$onScreenCaptured$0",
                chain -> client.rule().hideCapture ? null : chain.proceed());
        HookTools.deoptimizeMethods("android.app.IScreenCaptureObserver$Stub", loader, "onTransact");
        HookTools.deoptimizeMethods(captureObserver + "$$ExternalSyntheticLambda0", loader, "run");
        MediaIsolation media = new MediaIsolation(client);
        boolean mediaHooked = media.install(loader);
        boolean broadcasts = ScreenshotBroadcasts.install(client, loader, media);
        focus = new FocusIsolation(client);
        focus.install(loader);
        HookTools.methods("android.app.ActivityManager", loader, "getMyMemoryState", chain -> {
            Object result = chain.proceed();
            if (client.rule().foreground && !chain.getArgs().isEmpty()
                    && chain.getArg(0) instanceof ActivityManager.RunningAppProcessInfo info) makeForeground(info);
            return result;
        });
        HookTools.methods("android.app.ActivityManager", loader, "getRunningAppProcesses", chain -> {
            Object result = chain.proceed();
            if (client.rule().foreground && result instanceof List<?> list) {
                for (Object item : list) if (item instanceof ActivityManager.RunningAppProcessInfo info
                        && info.pid == Process.myPid()) makeForeground(info);
            }
            return result;
        });
        return broadcasts && mediaHooked && (Build.VERSION.SDK_INT < 34 || callback);
    }
    private static void makeForeground(ActivityManager.RunningAppProcessInfo info) {
        info.importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        info.importanceReasonCode = 0;
        info.importanceReasonPid = 0;
        info.importanceReasonComponent = null;
    }
}
