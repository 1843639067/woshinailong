package com.whoiswei.bushinailong.hook;

import android.app.Activity;
import android.view.View;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.whoiswei.bushinailong.config.RuntimeState;
import io.github.libxposed.api.XposedInterface;

final class FocusIsolation {
    private static final String[] CALLBACKS = {
            "onWindowFocusChanged", "dispatchWindowFocusChanged", "onTopResumedActivityChanged"
    };
    private final RuleClient client;
    private final Set<Class<?>> watched = ConcurrentHashMap.newKeySet();
    private final Set<Method> hooked = ConcurrentHashMap.newKeySet();
    private final Map<String, Boolean> callers = new ConcurrentHashMap<>();
    private ClassLoader applicationLoader;
    private volatile boolean failed;

    FocusIsolation(RuleClient client) { this.client = client; }

    boolean healthy() { return !failed; }

    boolean install(ClassLoader loader) {
        applicationLoader = loader;
        boolean activityQuery = query(Activity.class);
        boolean viewQuery = query(View.class);
        boolean activities = HookTools.methods(Activity.class, "attach", chain -> {
            watch(chain.getThisObject());
            return chain.proceed();
        });
        boolean views = false;
        for (Constructor<?> constructor : View.class.getDeclaredConstructors()) {
            try {
                HookTools.hook(constructor, chain -> {
                    watch(chain.getThisObject());
                    Object result = chain.proceed();
                    watch(chain.getThisObject());
                    return result;
                });
                views = true;
            } catch (Throwable error) { fail("watch View construction", error); }
        }
        boolean attaching = HookTools.methods(View.class, "dispatchAttachedToWindow", chain -> {
            watch(chain.getThisObject());
            return chain.proceed();
        });
        boolean windows = HookTools.methods("android.view.Window", loader, "setCallback", chain -> {
            if (!chain.getArgs().isEmpty()) watch(chain.getArg(0));
            return chain.proceed();
        });
        boolean listeners = HookTools.methods("android.view.ViewTreeObserver", loader,
                "addOnWindowFocusChangeListener", chain -> {
                    if (!chain.getArgs().isEmpty()) watch(chain.getArg(0));
                    return chain.proceed();
                });
        if (!(activityQuery && viewQuery && activities && views && attaching && windows && listeners)) {
            fail("install application focus isolation", new IllegalStateException("Required focus entry unavailable"));
        }
        HookTools.deoptimizeMethods("android.view.ViewRootImpl", loader, "dispatchFocusEvent");
        HookTools.deoptimizeMethods("android.view.ViewGroup", loader, "dispatchWindowFocusChanged");
        HookTools.deoptimizeMethods("com.android.internal.policy.DecorView", loader, "onWindowFocusChanged");
        HookTools.deoptimizeMethods("android.app.Activity", loader, "performTopResumedActivityChanged");
        HookTools.log("Application focus hooks: activity=" + activityQuery + " view=" + viewQuery
                + " callbacks=" + (activities && views && windows && listeners)
                + "; ViewRoot, IME and pause/stop remain real");
        return healthy();
    }

    private boolean enabled() { return !failed && client.rule().foreground; }

    private boolean query(Class<?> owner) {
        try {
            Method method = owner.getDeclaredMethod("hasWindowFocus");
            if (!hooked.add(method)) return true;
            HookTools.hook(method, chain -> {
                Object result = chain.proceed();
                if (!enabled()) return result;
                try {
                    if (Activity.class.isAssignableFrom(owner) || applicationQuery(chain)) return true;
                    // IMM can call a custom View override too. Its query must remain real.
                    return realFocus(chain.getThisObject());
                }
                catch (Throwable error) {
                    fail("evaluate focus query", error);
                    return result;
                }
            });
            return true;
        } catch (NoSuchMethodException ignored) {
            return true;
        } catch (Throwable error) {
            fail("hook focus query " + owner.getName(), error);
            return false;
        }
    }

    private boolean applicationQuery(XposedInterface.Chain chain) {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        String runtimeChain = chain.getClass().getName();
        String name = FocusCallPolicy.caller(stack, (owner, method) -> runtimeChain.equals(owner)
                && ("proceed".equals(method) || "proceedWith".equals(method)));
        if (name == null) return false;
        return callers.computeIfAbsent(name, owner -> {
            Class<?> type = Reflect.findClassIfExists(owner, applicationLoader);
            return type == null ? !FocusCallPolicy.framework(owner) : !frameworkClass(type);
        });
    }

    private static boolean realFocus(Object receiver) {
        View view;
        if (receiver instanceof View value) view = value;
        else if (receiver instanceof Activity activity) {
            view = activity.getWindow() == null ? null : activity.getWindow().peekDecorView();
        } else throw new IllegalStateException("Unexpected focus query receiver");
        if (view == null) return false;
        Object attach = Reflect.getObjectField(view, "mAttachInfo");
        return attach != null && Boolean.TRUE.equals(Reflect.getObjectField(attach, "mHasWindowFocus"));
    }

    private synchronized void watch(Object receiver) {
        if (receiver == null || failed) return;
        Class<?> type = receiver.getClass();
        if (!watched.add(type)) return;
        List<Class<?>> hierarchy = new ArrayList<>();
        for (Class<?> current = type; current != null; current = current.getSuperclass()) hierarchy.add(current);
        try {
            // Install all real-state superclass guards before enabling any app callback.
            for (Class<?> current : hierarchy) if (frameworkClass(current)) callbacks(current, false);
            for (Class<?> current : hierarchy) if (!frameworkClass(current)) {
                if (View.class.isAssignableFrom(current) || Activity.class.isAssignableFrom(current)) query(current);
                callbacks(current, true);
            }
        } catch (Throwable error) { fail("watch focus callbacks " + type.getName(), error); }
    }

    private static boolean frameworkClass(Class<?> type) {
        return type.getClassLoader() == View.class.getClassLoader();
    }

    private void callbacks(Class<?> owner, boolean application) throws Throwable {
        for (String name : CALLBACKS) {
            Method method;
            try { method = owner.getDeclaredMethod(name, boolean.class); }
            catch (NoSuchMethodException ignored) { continue; }
            if (method.getReturnType() != void.class || Modifier.isStatic(method.getModifiers())
                    || Modifier.isAbstract(method.getModifiers()) || Modifier.isNative(method.getModifiers())
                    || !hooked.add(method)) continue;
            FocusDispatchScope.Kind kind = "onTopResumedActivityChanged".equals(name)
                    ? FocusDispatchScope.Kind.TOP_RESUMED : FocusDispatchScope.Kind.WINDOW;
            XposedInterface.Hooker hook = chain -> {
                boolean supplied = (Boolean) chain.getArg(0);
                boolean actual = FocusDispatchScope.actual(chain.getThisObject(), kind, supplied);
                if (!application) {
                    return actual == supplied ? chain.proceed() : proceed(chain, actual);
                }
                if (!enabled()) return chain.proceed();
                try (FocusDispatchScope scope = FocusDispatchScope.enter(chain.getThisObject(), kind, actual)) {
                    return supplied ? chain.proceed() : proceed(chain, true);
                }
            };
            HookTools.hook(method, hook);
            if (application && !HookTools.api().deoptimize(method)) {
                throw new IllegalStateException("Callback deoptimization rejected: " + method);
            }
        }
    }

    private static Object proceed(XposedInterface.Chain chain, boolean focused) throws Throwable {
        Object[] arguments = chain.getArgs().toArray();
        arguments[0] = focused;
        return chain.proceed(arguments);
    }

    private void fail(String operation, Throwable error) {
        failed = true;
        HookTools.logOnce(operation, error);
        if (client.rule().foreground) client.report(RuntimeState.APP_FAILED);
    }
}
