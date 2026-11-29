package com.whoiswei.bushinailong.hook;

import android.app.Application;
import android.content.Context;
import java.util.concurrent.atomic.AtomicBoolean;
import com.whoiswei.bushinailong.config.RuntimeState;
import io.github.libxposed.api.XposedModule;

public final class IsolationModule extends XposedModule {
    private final AtomicBoolean installed = new AtomicBoolean();
    @Override public void onModuleLoaded(ModuleLoadedParam param) {
        HookTools.initialize(this);
        HookTools.log("BushiNailong modern API=" + getApiVersion() + " process=" + param.getProcessName());
    }
    @Override public void onSystemServerStarting(SystemServerStartingParam param) {
        if (installed.compareAndSet(false, true)) SystemPrivacy.install(param.getClassLoader());
    }
    @Override public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage() || "com.whoiswei.bushinailong".equals(param.getPackageName())
                || !installed.compareAndSet(false, true)) return;
        RuleClient client = new RuleClient(earlyContext(param.getPackageName(), param.getClassLoader()),
                param.getPackageName(), false);
        client.loadInitial();
        boolean capture = true;
        boolean behavior = false;
        boolean secureWindow = false;
        try { secureWindow = SecureWindowIsolation.install(client, param.getClassLoader(), param.getPackageName()); }
        catch (Throwable error) { HookTools.logOnce("install per-app secure flag removal " + param.getPackageName(), error); }
        try { CaptureIsolation.install(client, param.getClassLoader()); }
        catch (Throwable error) {
            capture = false;
            HookTools.logOnce("install capture isolation " + param.getPackageName(), error);
        }
        try { behavior = BehaviorIsolation.install(client, param.getClassLoader()); }
        catch (Throwable error) { HookTools.logOnce("install behavior isolation " + param.getPackageName(), error); }
        boolean captureInstalled = capture;
        boolean behaviorInstalled = behavior;
        boolean secureWindowInstalled = secureWindow;
        Runnable report = () -> client.report(
                client.rule().security && !captureInstalled || client.rule().hideCapture && !behaviorInstalled
                        || client.rule().foreground && !BehaviorIsolation.foregroundHealthy()
                        || client.rule().disableSecure && (!secureWindowInstalled || !SecureWindowIsolation.healthy())
                        ? RuntimeState.APP_FAILED : RuntimeState.APP_READY);
        client.start(report);
        report.run();
        // Install before Application construction and attachBaseContext, including cold receiver launches.
        HookTools.hook(Reflect.exactMethod(Application.class, "attach", Context.class), chain -> {
            client.attachContext((Context) chain.getArg(0));
            client.loadInitial();
            report.run();
            return chain.proceed();
        });
    }

    private static Context earlyContext(String pkg, ClassLoader loader) {
        try {
            Object thread = Reflect.callStaticMethod(Reflect.findClass("android.app.ActivityThread", loader),
                    "currentActivityThread");
            Context system = (Context) Reflect.callMethod(thread, "getSystemContext");
            // Resource-only context: read authoritative rules without constructing the target Application.
            return system.createPackageContext(pkg, 0);
        } catch (Throwable error) {
            HookTools.logOnce("early rule context " + pkg, error);
            return null;
        }
    }
}
