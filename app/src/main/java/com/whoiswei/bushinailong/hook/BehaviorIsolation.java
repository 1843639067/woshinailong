package com.whoiswei.bushinailong.hook;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.os.Build;
import android.os.Process;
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
                int myPid = Process.myPid();
                int myUid = Process.myUid();
                for (Object item : list) {
                    if (item instanceof ActivityManager.RunningAppProcessInfo info
                            && ForegroundStatePolicy.matchesAppProcess(info.pid, info.uid, myPid, myUid)) {
                        makeForeground(info);
                    }
                }
            }
            return result;
        });
        HookTools.methods("android.app.ActivityManager", loader, "getRunningTasks", chain -> {
            Object result = chain.proceed();
            if (client.rule().foreground && result instanceof List<?> list && !list.isEmpty()
                    && focus != null && focus.applicationCaller(chain, "getRunningTasks", false)) {
                for (Object item : list) sanitizeTaskInfo(item, client.packageName(), false);
            }
            return result;
        });
        HookTools.methods("android.app.ActivityManager$AppTask", loader, "getTaskInfo", chain -> {
            Object result = chain.proceed();
            if (client.rule().foreground && result != null
                    && focus != null && focus.applicationCaller(chain, "getTaskInfo", false)) {
                sanitizeTaskInfo(result, client.packageName(), true);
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
        Reflect.setFieldIfExists(info, "importanceReasonImportance", 0);
        Reflect.setFieldIfExists(info, "isFocused", Boolean.TRUE);
        Reflect.setFieldIfExists(info, "processState", ForegroundStatePolicy.PROCESS_STATE_TOP);
        Reflect.setFieldIfExists(info, "lastTrimLevel", 0);
        Reflect.setFieldIfExists(info, "lru", 0);
    }

    private static void sanitizeTaskInfo(Object taskInfo, String appPkg, boolean ownAppTask) {
        if (taskInfo == null) return;
        if (!ownAppTask) {
            ComponentName top = Reflect.getFieldIfExists(taskInfo, "topActivity") instanceof ComponentName c ? c : null;
            ComponentName base = Reflect.getFieldIfExists(taskInfo, "baseActivity") instanceof ComponentName c ? c : null;
            int taskUid = ForegroundStatePolicy.resolveTaskUid(
                    Reflect.getFieldIfExists(taskInfo, "effectiveUid"),
                    Reflect.getFieldIfExists(taskInfo, "uid"));
            if (!ForegroundStatePolicy.matchesAppTask(appPkg, Process.myUid(),
                    top == null ? null : top.getPackageName(),
                    base == null ? null : base.getPackageName(), taskUid)) {
                return;
            }
        }
        Reflect.setFieldIfExists(taskInfo, "isFocused", Boolean.TRUE);
        Reflect.setFieldIfExists(taskInfo, "isVisible", Boolean.TRUE);
        Reflect.setFieldIfExists(taskInfo, "isVisibleRequested", Boolean.TRUE);
        Object config = Reflect.getFieldIfExists(taskInfo, "configuration");
        Object winConfig = config == null ? null : Reflect.getFieldIfExists(config, "windowConfiguration");
        if (winConfig != null) {
            Object modeObj = Reflect.getFieldIfExists(winConfig, "mWindowingMode");
            if (modeObj instanceof Integer mode && ForegroundStatePolicy.isNonFullscreenWindowingMode(mode)) {
                Reflect.setFieldIfExists(winConfig, "mWindowingMode", ForegroundStatePolicy.WINDOWING_MODE_FULLSCREEN);
            }
            Object aotObj = Reflect.getFieldIfExists(winConfig, "mAlwaysOnTop");
            if (aotObj instanceof Integer aot && aot == ForegroundStatePolicy.ALWAYS_ON_TOP_ON) {
                Reflect.setFieldIfExists(winConfig, "mAlwaysOnTop", ForegroundStatePolicy.ALWAYS_ON_TOP_OFF);
            }
        }
    }
}
