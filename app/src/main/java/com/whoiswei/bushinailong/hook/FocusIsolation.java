package com.whoiswei.bushinailong.hook;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.os.Message;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowId;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.whoiswei.bushinailong.config.RuntimeState;
import io.github.libxposed.api.XposedInterface;

final class FocusIsolation {
    private static final String DECOR_VIEW_CLASS = "com.android.internal.policy.DecorView";
    private static final ThreadLocal<Integer> DETACHING = new ThreadLocal<>();
    private final RuleClient client;
    private final Set<Class<?>> watched = ConcurrentHashMap.newKeySet();
    private final Set<Class<?>> watchedHandlers = ConcurrentHashMap.newKeySet();
    private final Set<Method> hooked = ConcurrentHashMap.newKeySet();
    private final Map<String, Boolean> callers = new ConcurrentHashMap<>();
    private ClassLoader applicationLoader;
    private volatile boolean failed;

    FocusIsolation(RuleClient client) { this.client = client; }

    boolean healthy() { return !failed; }

    boolean install(ClassLoader loader) {
        applicationLoader = loader;
        boolean activityQuery = queryFocus(Activity.class, true);
        boolean viewQuery = queryFocus(View.class, true);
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
            } catch (Throwable error) { HookTools.logOnce("watch View construction " + constructor, error); }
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

        // Proactively guard core framework callback superclasses before any app callbacks run.
        callbacks(Activity.class, false);
        callbacks(Dialog.class, false);
        callbacks(View.class, false);

        // Best-effort small-window, visibility, multi-window, WebView, WindowId, TPL and MotionEvent hooks.
        installViewDetachTracking();
        installViewTreeObserverDispatch(loader);
        installActivityStateHooks();
        installWindowConfigurationHooks(loader);
        queryWindowVisibility(View.class);
        installWindowIdHooks(loader);
        installTrustedPresentationHooks(loader);
        installMotionEventHooks();

        // ART deoptimizations across Android 12-17 focus, visibility and multi-window dispatchers.
        HookTools.deoptimizeMethods("android.view.ViewRootImpl", loader, "dispatchFocusEvent");
        HookTools.deoptimizeMethods("android.view.ViewRootImpl", loader, "handleWindowFocusChanged");
        HookTools.deoptimizeMethods("android.view.ViewRootImpl", loader, "windowFocusChanged");
        HookTools.deoptimizeMethods("android.view.ViewRootImpl", loader, "dispatchDetachedFromWindow");
        HookTools.deoptimizeMethods("android.view.View", loader, "dispatchWindowFocusChanged");
        HookTools.deoptimizeMethods("android.view.ViewGroup", loader, "dispatchWindowFocusChanged");
        HookTools.deoptimizeMethods("android.view.View", loader, "dispatchDetachedFromWindow");
        HookTools.deoptimizeMethods("android.view.ViewGroup", loader, "dispatchDetachedFromWindow");
        HookTools.deoptimizeMethods(DECOR_VIEW_CLASS, loader, "onWindowFocusChanged");
        HookTools.deoptimizeMethods(DECOR_VIEW_CLASS, loader, "dispatchWindowFocusChanged");
        HookTools.deoptimizeMethods("android.view.ViewTreeObserver", loader, "dispatchOnWindowFocusChange");
        HookTools.deoptimizeMethods("android.app.Activity", loader, "performTopResumedActivityChanged");
        HookTools.deoptimizeMethods("android.app.ActivityThread", loader, "reportTopResumedActivityChanged");
        HookTools.deoptimizeMethods("android.app.Activity", loader, "dispatchMultiWindowModeChanged");
        HookTools.deoptimizeMethods("android.app.Activity", loader, "dispatchPictureInPictureModeChanged");
        HookTools.deoptimizeMethods("android.view.View", loader, "dispatchWindowVisibilityChanged");
        HookTools.deoptimizeMethods("android.view.ViewGroup", loader, "dispatchWindowVisibilityChanged");
        HookTools.deoptimizeMethods("android.view.View", loader, "dispatchVisibilityAggregated");
        HookTools.deoptimizeMethods("android.view.ViewGroup", loader, "dispatchVisibilityAggregated");
        HookTools.deoptimizeMethods("android.window.ITrustedPresentationListener$Stub", loader, "onTransact");

        HookTools.log("Application focus hooks: activity=" + activityQuery + " view=" + viewQuery
                + " callbacks=" + (activities && views && windows && listeners)
                + "; ViewRoot, IME and pause/stop remain real");
        return healthy();
    }

    private boolean enabled() { return !failed && client.rule().foreground; }

    private boolean queryFocus(Class<?> owner, boolean required) {
        try {
            Method method = owner.getDeclaredMethod("hasWindowFocus");
            if (!ForegroundStatePolicy.isHookableQueryMethod(method, boolean.class) || !hooked.add(method)) return true;
            HookTools.hook(method, chain -> {
                Object result = chain.proceed();
                if (!enabled()) return result;
                try {
                    if (Activity.class.isAssignableFrom(owner)) return true;
                    if (owner == View.class && Boolean.TRUE.equals(result)) return result;
                    if (applicationCaller(chain, "hasWindowFocus", true)) return true;
                    // IMM can call a custom View override too. Its query must remain real.
                    return realFocus(chain.getThisObject());
                } catch (Throwable error) {
                    HookTools.logOnce("evaluate focus query " + owner.getName(), error);
                    return result;
                }
            });
            return true;
        } catch (NoSuchMethodException ignored) {
            return true;
        } catch (Throwable error) {
            if (required) fail("hook focus query " + owner.getName(), error);
            else HookTools.logOnce("hook focus query " + owner.getName(), error);
            return false;
        }
    }

    private void queryWindowVisibility(Class<?> owner) {
        try {
            Method method = owner.getDeclaredMethod("getWindowVisibility");
            if (!ForegroundStatePolicy.isHookableQueryMethod(method, int.class) || !hooked.add(method)) return;
            HookTools.hook(method, chain -> {
                Object result = chain.proceed();
                if (!enabled() || !(chain.getThisObject() instanceof View view)) return result;
                try {
                    if (owner == View.class && Integer.valueOf(View.VISIBLE).equals(result)) return result;
                    if (applicationCaller(chain, "getWindowVisibility", true)) {
                        int real = result instanceof Integer v ? v : View.GONE;
                        return ForegroundStatePolicy.spoofWindowVisibility(
                                view.isAttachedToWindow(), isOwnVisibilityChainVisible(view),
                                isHostAlive(view), isDetaching(), real);
                    }
                    return owner == View.class ? result : realWindowVisibility(view);
                } catch (Throwable error) {
                    HookTools.logOnce("evaluate window visibility query " + owner.getName(), error);
                    return result;
                }
            });
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable error) {
            HookTools.logOnce("hook window visibility query " + owner.getName(), error);
        }
    }

    private void queryBooleanFalse(Class<?> owner, String methodName) {
        try {
            Method method = owner.getDeclaredMethod(methodName);
            if (!ForegroundStatePolicy.isHookableQueryMethod(method, boolean.class) || !hooked.add(method)) return;
            HookTools.hook(method, chain -> {
                Object result = chain.proceed();
                if (!enabled() || !Boolean.TRUE.equals(result)) return result;
                return applicationCaller(chain, methodName, false) ? Boolean.FALSE : result;
            });
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable error) {
            HookTools.logOnce("hook boolean query " + owner.getName() + "#" + methodName, error);
        }
    }

    private void installViewDetachTracking() {
        XposedInterface.Hooker trackDetach = chain -> {
            Integer previous = DETACHING.get();
            int depth = (previous == null ? 0 : previous) + 1;
            DETACHING.set(depth);
            try {
                return chain.proceed();
            } finally {
                if (previous == null || previous <= 0) DETACHING.remove();
                else DETACHING.set(previous);
            }
        };
        HookTools.methods(View.class, "dispatchDetachedFromWindow", trackDetach);
        HookTools.methods(ViewGroup.class, "dispatchDetachedFromWindow", trackDetach);
    }

    private static boolean isDetaching() {
        Integer depth = DETACHING.get();
        return depth != null && depth > 0;
    }

    private void installActivityStateHooks() {
        queryBooleanFalse(Activity.class, "isInMultiWindowMode");
        queryBooleanFalse(Activity.class, "isInPictureInPictureMode");
        // Activity.isResumed() is @hide; resolve via HookTools.methods to avoid private-API lint errors.
        HookTools.methods(Activity.class, "isResumed", chain -> {
            Object result = chain.proceed();
            if (!enabled() || Boolean.TRUE.equals(result) || !(chain.getThisObject() instanceof Activity activity)) {
                return result;
            }
            try {
                if (!shouldSpoofResumed(activity)) return result;
                return applicationCaller(chain, "isResumed", false) ? Boolean.TRUE : result;
            } catch (Throwable error) {
                HookTools.logOnce("evaluate Activity.isResumed", error);
                return result;
            }
        });
    }

    private void installWindowConfigurationHooks(ClassLoader loader) {
        Class<?> winConfig = Reflect.findClassIfExists("android.app.WindowConfiguration", loader);
        if (winConfig != null) {
            optionalExact(winConfig, "getWindowingMode", chain -> {
                Object result = chain.proceed();
                if (!enabled() || !(result instanceof Integer mode)
                        || !ForegroundStatePolicy.isNonFullscreenWindowingMode(mode)) {
                    return result;
                }
                return applicationCaller(chain, "getWindowingMode", false)
                        ? ForegroundStatePolicy.WINDOWING_MODE_FULLSCREEN : result;
            });
            optionalExact(winConfig, "inMultiWindowMode", chain -> {
                Object result = chain.proceed();
                if (!enabled() || !Boolean.TRUE.equals(result)) return result;
                return applicationCaller(chain, "inMultiWindowMode", false) ? Boolean.FALSE : result;
            }, int.class);
            optionalExact(winConfig, "isFloating", chain -> {
                Object result = chain.proceed();
                if (!enabled() || !Boolean.TRUE.equals(result)) return result;
                return applicationCaller(chain, "isFloating", false) ? Boolean.FALSE : result;
            }, int.class);
            optionalExact(winConfig, "tasksAreFloating", chain -> {
                Object result = chain.proceed();
                if (!enabled() || !Boolean.TRUE.equals(result)) return result;
                return applicationCaller(chain, "tasksAreFloating", false) ? Boolean.FALSE : result;
            });
            optionalExact(winConfig, "isAlwaysOnTop", chain -> {
                Object result = chain.proceed();
                if (!enabled() || !Boolean.TRUE.equals(result)) return result;
                return applicationCaller(chain, "isAlwaysOnTop", false) ? Boolean.FALSE : result;
            });
            optionalExact(winConfig, "toString", chain -> sanitizeConfigToString(chain));
        }
        optionalExact(Configuration.class, "toString", chain -> sanitizeConfigToString(chain));
    }

    private Object sanitizeConfigToString(XposedInterface.Chain chain) throws Throwable {
        Object result = chain.proceed();
        if (!enabled() || !(result instanceof String text)) return result;
        String sanitized = ForegroundStatePolicy.sanitizeConfigurationText(text);
        if (sanitized.equals(text)) return text;
        return applicationCaller(chain, "toString", false) ? sanitized : text;
    }

    private void installViewTreeObserverDispatch(ClassLoader loader) {
        Class<?> vto = Reflect.findClassIfExists("android.view.ViewTreeObserver", loader);
        if (vto == null) return;
        optionalExact(vto, "dispatchOnWindowFocusChange", chain -> {
            if (!enabled() || chain.getArgs().isEmpty()
                    || !(chain.getArg(0) instanceof Boolean hasFocus) || hasFocus) {
                return chain.proceed();
            }
            Object list = Reflect.getFieldIfExists(chain.getThisObject(), "mOnWindowFocusListeners");
            if (!(list instanceof Iterable<?> listeners)) return chain.proceed();
            for (Object item : listeners) {
                if (!(item instanceof ViewTreeObserver.OnWindowFocusChangeListener listener)) continue;
                if (isFrameworkReceiver(listener)) {
                    listener.onWindowFocusChanged(false);
                } else {
                    FocusDispatchScope.Kind kind = listener instanceof View
                            ? FocusDispatchScope.Kind.WINDOW : FocusDispatchScope.Kind.WINDOW_CALLBACK;
                    boolean delegating = ForegroundStatePolicy.isDelegatingWindowCallback(
                            listener instanceof Window.Callback, listener instanceof Activity,
                            listener instanceof Dialog);
                    try (FocusDispatchScope scope = FocusDispatchScope.enter(listener, kind, false, delegating)) {
                        listener.onWindowFocusChanged(true);
                    }
                }
            }
            return null;
        }, boolean.class);
    }

    private void installWindowIdHooks(ClassLoader loader) {
        optionalExact(WindowId.class, "isFocused", chain -> {
            Object result = chain.proceed();
            if (!enabled() || Boolean.TRUE.equals(result)) return result;
            return applicationCaller(chain, "isFocused", false) ? Boolean.TRUE : result;
        });
        Class<?> observerHandler = Reflect.findClassIfExists("android.view.WindowId$FocusObserver$H", loader);
        if (observerHandler != null) {
            optionalExact(observerHandler, "handleMessage", chain -> {
                if (enabled() && !chain.getArgs().isEmpty() && chain.getArg(0) instanceof Message msg) {
                    Object observer = findFocusObserver(chain.getThisObject());
                    boolean frameworkObserver = observer == null || isFrameworkReceiver(observer);
                    if (ForegroundStatePolicy.shouldDropWindowIdMessage(msg.what, frameworkObserver)) {
                        return null;
                    }
                }
                return chain.proceed();
            }, Message.class);
        }
    }

    private void installTrustedPresentationHooks(ClassLoader loader) {
        Class<?> tpl = Reflect.findClassIfExists(
                "android.view.WindowManagerGlobal$TrustedPresentationListener", loader);
        if (tpl == null) return;
        optionalExact(tpl, "onTrustedPresentationChanged", chain -> {
            if (!enabled() || chain.getArgs().size() < 2) return chain.proceed();
            if (chain.getArg(1) instanceof int[] outIds && ForegroundStatePolicy.hasOutOfTrustedIds(outIds)) {
                Object[] args = chain.getArgs().toArray();
                args[1] = new int[0];
                return chain.proceed(args);
            }
            return chain.proceed();
        }, int[].class, int[].class);
    }

    private void installMotionEventHooks() {
        optionalExact(MotionEvent.class, "getFlags", chain -> {
            Object result = chain.proceed();
            if (!enabled() || !(result instanceof Integer flags)
                    || !ForegroundStatePolicy.hasObscuredFlags(flags)) {
                return result;
            }
            return applicationCaller(chain, "getFlags", false)
                    ? ForegroundStatePolicy.clearObscuredFlags(flags) : result;
        });
    }

    boolean applicationCaller(XposedInterface.Chain chain, String methodName, boolean allowWebView) {
        try {
            StackTraceElement[] stack = Thread.currentThread().getStackTrace();
            String runtimeChain = chain.getClass().getName();
            String name = FocusCallPolicy.caller(stack, methodName, (owner, method) -> runtimeChain.equals(owner)
                    && ("proceed".equals(method) || "proceedWith".equals(method)));
            if (name == null) return false;
            if (allowWebView && FocusCallPolicy.webView(name)) return true;
            return callers.computeIfAbsent(name, owner -> {
                Class<?> type = Reflect.findClassIfExists(owner, applicationLoader);
                return type == null ? !FocusCallPolicy.framework(owner) : !frameworkClass(type);
            });
        } catch (Throwable error) {
            HookTools.logOnce("resolve focus caller " + methodName, error);
            return false;
        }
    }

    private static boolean realFocus(Object receiver) {
        View view;
        if (receiver instanceof View value) view = value;
        else if (receiver instanceof Activity activity) {
            view = activity.getWindow() == null ? null : activity.getWindow().peekDecorView();
        } else return false;
        if (view == null) return false;
        Object attach = Reflect.getFieldIfExists(view, "mAttachInfo");
        return attach != null && Boolean.TRUE.equals(Reflect.getFieldIfExists(attach, "mHasWindowFocus"));
    }

    private static int realWindowVisibility(View view) {
        if (view == null) return View.GONE;
        Object attach = Reflect.getFieldIfExists(view, "mAttachInfo");
        Object visibility = attach == null ? null : Reflect.getFieldIfExists(attach, "mWindowVisibility");
        return visibility instanceof Integer value ? value : View.GONE;
    }

    private static boolean shouldSpoofResumed(Activity activity) {
        Window window = activity.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        return decor != null && ForegroundStatePolicy.spoofResumed(
                activity.isFinishing(), activity.isDestroyed(), decor.isAttachedToWindow(), decor.getVisibility());
    }

    private static boolean isDecorView(View view) {
        return view != null && DECOR_VIEW_CLASS.equals(view.getClass().getName());
    }

    private static boolean isOwnVisibilityChainVisible(View view) {
        if (view == null || view.getVisibility() != View.VISIBLE) return false;
        ViewParent parent = view.getParent();
        while (parent instanceof View parentView) {
            if (isDecorView(parentView)) return parentView.getParent() != null;
            if (parentView.getVisibility() != View.VISIBLE) return false;
            parent = parentView.getParent();
        }
        return parent != null;
    }

    private static boolean isHostAlive(View view) {
        Context context = view.getContext();
        int depth = 0;
        while (context instanceof ContextWrapper wrapper && depth++ < 16) {
            if (context instanceof Activity activity) {
                return !activity.isFinishing() && !activity.isDestroyed();
            }
            Context base = wrapper.getBaseContext();
            if (base == null || base == context) break;
            context = base;
        }
        if (context instanceof Activity activity) {
            return !activity.isFinishing() && !activity.isDestroyed();
        }
        return true;
    }

    private static boolean isDescendantView(Object ancestor, Object candidate) {
        if (!(ancestor instanceof View ancestorView) || !(candidate instanceof View view) || ancestor == candidate) {
            return false;
        }
        ViewParent parent = view.getParent();
        int depth = 0;
        while (parent != null && depth++ < 128) {
            if (parent == ancestorView) return true;
            parent = parent.getParent();
        }
        return false;
    }

    private static Object findFocusObserver(Object handler) {
        if (handler == null) return null;
        Object direct = Reflect.getFieldIfExists(handler, "this$0");
        if (direct instanceof WindowId.FocusObserver) return direct;
        for (Field field : handler.getClass().getDeclaredFields()) {
            if (WindowId.FocusObserver.class.isAssignableFrom(field.getType())) {
                try {
                    field.setAccessible(true);
                    return field.get(handler);
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private synchronized void watch(Object receiver) {
        if (receiver == null || failed) return;
        Class<?> type = receiver.getClass();
        if (Proxy.isProxyClass(type)) {
            watchProxy(receiver);
            return;
        }
        if (!watched.add(type)) return;
        try {
            List<Class<?>> hierarchy = ForegroundStatePolicy.collectHierarchy(type);
            // Install all real-state superclass guards before enabling any app callback.
            for (Class<?> current : hierarchy) if (isFrameworkGuard(current)) callbacks(current, false);
            for (Class<?> current : hierarchy) if (!isFrameworkGuard(current)) {
                if (View.class.isAssignableFrom(current) || Activity.class.isAssignableFrom(current)) {
                    queryFocus(current, false);
                }
                if (View.class.isAssignableFrom(current)) {
                    queryWindowVisibility(current);
                }
                if (Activity.class.isAssignableFrom(current)) {
                    queryBooleanFalse(current, "isInMultiWindowMode");
                    queryBooleanFalse(current, "isInPictureInPictureMode");
                }
                callbacks(current, true);
            }
        } catch (Throwable error) {
            HookTools.logOnce("watch focus callbacks " + type.getName(), error);
        }
    }

    private void watchProxy(Object proxy) {
        try {
            InvocationHandler handler = Proxy.getInvocationHandler(proxy);
            if (handler == null) return;
            Class<?> handlerType = handler.getClass();
            if (Proxy.isProxyClass(handlerType) || !watchedHandlers.add(handlerType)) return;
            for (Class<?> current : ForegroundStatePolicy.collectHierarchy(handlerType)) {
                if (isFrameworkGuard(current)) continue;
                Method invoke;
                try { invoke = current.getDeclaredMethod("invoke", Object.class, Method.class, Object[].class); }
                catch (NoSuchMethodException ignored) { continue; }
                if (!ForegroundStatePolicy.isHookableInvocationHandlerMethod(invoke) || !hooked.add(invoke)) continue;
                HookTools.hook(invoke, chain -> {
                    if (!enabled() || chain.getArgs().size() < 3) return chain.proceed();
                    Object proxyArg = chain.getArg(0);
                    Method invoked = chain.getArg(1) instanceof Method m ? m : null;
                    Object[] invokeArgs = chain.getArg(2) instanceof Object[] a ? a : null;
                    if (invoked == null || invokeArgs == null
                            || !"onWindowFocusChanged".equals(invoked.getName())
                            || invokeArgs.length != 1 || !(invokeArgs[0] instanceof Boolean supplied)
                            || (!(proxyArg instanceof Window.Callback)
                            && !(proxyArg instanceof ViewTreeObserver.OnWindowFocusChangeListener))) {
                        return chain.proceed();
                    }
                    FocusDispatchScope.Kind kind = proxyArg instanceof View
                            ? FocusDispatchScope.Kind.WINDOW : FocusDispatchScope.Kind.WINDOW_CALLBACK;
                    boolean actual = FocusDispatchScope.actual(proxyArg, kind, supplied);
                    boolean delegating = ForegroundStatePolicy.isDelegatingWindowCallback(
                            proxyArg instanceof Window.Callback, proxyArg instanceof Activity,
                            proxyArg instanceof Dialog);
                    try (FocusDispatchScope scope = FocusDispatchScope.enter(proxyArg, kind, actual, delegating)) {
                        if (supplied) return chain.proceed();
                        Object[] wrapped = chain.getArgs().toArray();
                        Object[] spoofed = invokeArgs.clone();
                        spoofed[0] = Boolean.TRUE;
                        wrapped[2] = spoofed;
                        return chain.proceed(wrapped);
                    }
                });
                tryDeoptimize(invoke);
            }
        } catch (Throwable error) {
            HookTools.logOnce("watch proxy focus handler " + proxy.getClass().getName(), error);
        }
    }

    private static boolean frameworkClass(Class<?> type) {
        return type.getClassLoader() == View.class.getClassLoader();
    }

    private static boolean isFrameworkGuard(Class<?> type) {
        return frameworkClass(type) && !FocusCallPolicy.isAppFocusBoundary(type.getName());
    }

    private static boolean isFrameworkReceiver(Object receiver) {
        Class<?> effective = ForegroundStatePolicy.effectiveReceiverClass(receiver);
        return effective != null && isFrameworkGuard(effective);
    }

    private void callbacks(Class<?> owner, boolean application) {
        hookWindowFocusCallback(owner, "onWindowFocusChanged", application);
        hookWindowFocusCallback(owner, "dispatchWindowFocusChanged", application);
        hookBooleanCallback(owner, "onTopResumedActivityChanged", FocusDispatchScope.Kind.TOP_RESUMED,
                true, application, boolean.class);
        hookBooleanCallback(owner, "onMultiWindowModeChanged", FocusDispatchScope.Kind.MULTI_WINDOW,
                false, application, boolean.class);
        hookBooleanCallback(owner, "onMultiWindowModeChanged", FocusDispatchScope.Kind.MULTI_WINDOW,
                false, application, boolean.class, Configuration.class);
        hookBooleanCallback(owner, "onPictureInPictureModeChanged", FocusDispatchScope.Kind.PIP,
                false, application, boolean.class);
        hookBooleanCallback(owner, "onPictureInPictureModeChanged", FocusDispatchScope.Kind.PIP,
                false, application, boolean.class, Configuration.class);
        hookWindowVisibilityCallback(owner, application);
        hookVisibilityAggregatedCallback(owner, application);
    }

    private void hookWindowFocusCallback(Class<?> owner, String name, boolean application) {
        Method method = findCallbackMethod(owner, name, boolean.class);
        if (method == null || !hooked.add(method)) return;
        boolean dispatchMethod = "dispatchWindowFocusChanged".equals(name);
        XposedInterface.Hooker hook = chain -> {
            Object receiver = chain.getThisObject();
            boolean supplied = (Boolean) chain.getArg(0);
            FocusDispatchScope.Kind kind = dispatchMethod || receiver instanceof View
                    ? FocusDispatchScope.Kind.WINDOW : FocusDispatchScope.Kind.WINDOW_CALLBACK;
            boolean actual = kind == FocusDispatchScope.Kind.WINDOW
                    ? FocusDispatchScope.actual(receiver, kind, supplied, FocusIsolation::isDescendantView)
                    : FocusDispatchScope.actual(receiver, kind, supplied);
            if (!application) {
                return actual == supplied ? chain.proceed() : proceedBoolean(chain, actual);
            }
            if (!enabled()) return chain.proceed();
            boolean delegating = kind == FocusDispatchScope.Kind.WINDOW_CALLBACK
                    && ForegroundStatePolicy.isDelegatingWindowCallback(
                    receiver instanceof Window.Callback, receiver instanceof Activity, receiver instanceof Dialog);
            try (FocusDispatchScope scope = FocusDispatchScope.enter(receiver, kind, actual, delegating)) {
                return supplied ? chain.proceed() : proceedBoolean(chain, true);
            }
        };
        installCallbackHook(method, hook, application);
    }

    private void hookBooleanCallback(Class<?> owner, String name, FocusDispatchScope.Kind kind,
                                     boolean spoofedValue, boolean application, Class<?>... params) {
        Method method = findCallbackMethod(owner, name, params);
        if (method == null || !hooked.add(method)) return;
        XposedInterface.Hooker hook = chain -> {
            Object receiver = chain.getThisObject();
            boolean supplied = (Boolean) chain.getArg(0);
            boolean actual = FocusDispatchScope.actual(receiver, kind, supplied);
            if (!application) {
                return actual == supplied ? chain.proceed() : proceedBoolean(chain, actual);
            }
            if (!enabled()) return chain.proceed();
            try (FocusDispatchScope scope = FocusDispatchScope.enter(receiver, kind, actual)) {
                return supplied == spoofedValue ? chain.proceed() : proceedBoolean(chain, spoofedValue);
            }
        };
        installCallbackHook(method, hook, application);
    }

    private void hookWindowVisibilityCallback(Class<?> owner, boolean application) {
        Method method = findCallbackMethod(owner, "onWindowVisibilityChanged", int.class);
        if (method == null || !hooked.add(method)) return;
        XposedInterface.Hooker hook = chain -> {
            Object receiver = chain.getThisObject();
            int supplied = (Integer) chain.getArg(0);
            int actual = FocusDispatchScope.actualInt(receiver, FocusDispatchScope.Kind.WINDOW_VISIBILITY,
                    supplied, FocusIsolation::isDescendantView);
            if (!application) {
                return actual == supplied ? chain.proceed() : proceedInt(chain, actual);
            }
            if (!enabled() || !(receiver instanceof View view)) return chain.proceed();
            int desired = ForegroundStatePolicy.spoofWindowVisibility(
                    view.isAttachedToWindow(), isOwnVisibilityChainVisible(view),
                    isHostAlive(view), isDetaching(), supplied);
            if (desired == supplied && actual == supplied) return chain.proceed();
            try (FocusDispatchScope scope = FocusDispatchScope.enterInt(
                    receiver, FocusDispatchScope.Kind.WINDOW_VISIBILITY, actual)) {
                return desired == supplied ? chain.proceed() : proceedInt(chain, desired);
            }
        };
        installCallbackHook(method, hook, application);
    }

    private void hookVisibilityAggregatedCallback(Class<?> owner, boolean application) {
        Method method = findCallbackMethod(owner, "onVisibilityAggregated", boolean.class);
        if (method == null || !hooked.add(method)) return;
        XposedInterface.Hooker hook = chain -> {
            Object receiver = chain.getThisObject();
            boolean supplied = (Boolean) chain.getArg(0);
            boolean actual = FocusDispatchScope.actual(receiver, FocusDispatchScope.Kind.VISIBILITY_AGGREGATED,
                    supplied, FocusIsolation::isDescendantView);
            if (!application) {
                return actual == supplied ? chain.proceed() : proceedBoolean(chain, actual);
            }
            if (!enabled() || !(receiver instanceof View view)) return chain.proceed();
            boolean desired = ForegroundStatePolicy.spoofVisibilityAggregated(
                    view.isAttachedToWindow(), isOwnVisibilityChainVisible(view),
                    isHostAlive(view), isDetaching(), supplied);
            if (desired == supplied && actual == supplied) return chain.proceed();
            try (FocusDispatchScope scope = FocusDispatchScope.enter(
                    receiver, FocusDispatchScope.Kind.VISIBILITY_AGGREGATED, actual)) {
                return desired == supplied ? chain.proceed() : proceedBoolean(chain, desired);
            }
        };
        installCallbackHook(method, hook, application);
    }

    private static Method findCallbackMethod(Class<?> owner, String name, Class<?>... params) {
        try {
            Method method = owner.getDeclaredMethod(name, params);
            return ForegroundStatePolicy.isHookableCallbackMethod(method) ? method : null;
        } catch (NoSuchMethodException | LinkageError | RuntimeException ignored) {
            return null;
        }
    }

    private void installCallbackHook(Method method, XposedInterface.Hooker hook, boolean application) {
        try {
            HookTools.hook(method, hook);
        } catch (Throwable error) {
            HookTools.logOnce("hook callback " + method, error);
            return;
        }
        if (application) tryDeoptimize(method);
    }

    private static void tryDeoptimize(Method method) {
        try {
            if (!HookTools.api().deoptimize(method)) {
                HookTools.logOnce("deoptimize callback " + method,
                        new IllegalStateException("Callback deoptimization rejected"));
            }
        } catch (Throwable error) {
            HookTools.logOnce("deoptimize callback " + method, error);
        }
    }

    private void optionalExact(Class<?> type, String name, XposedInterface.Hooker callback, Class<?>... params) {
        try {
            Method method = type.getDeclaredMethod(name, params);
            if (!hooked.add(method)) return;
            HookTools.hook(method, callback);
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable error) {
            HookTools.logOnce("install optional focus hook " + type.getName() + "#" + name, error);
        }
    }

    private static Object proceedBoolean(XposedInterface.Chain chain, boolean value) throws Throwable {
        Object[] arguments = chain.getArgs().toArray();
        arguments[0] = value;
        return chain.proceed(arguments);
    }

    private static Object proceedInt(XposedInterface.Chain chain, int value) throws Throwable {
        Object[] arguments = chain.getArgs().toArray();
        arguments[0] = value;
        return chain.proceed(arguments);
    }

    private void fail(String operation, Throwable error) {
        failed = true;
        HookTools.logOnce(operation, error);
        if (client.rule().foreground) client.report(RuntimeState.APP_FAILED);
    }
}
