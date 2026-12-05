package com.whoiswei.bushinailong.hook;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ForegroundStatePolicyTest {
    private interface BaseCallback {
        default void onWindowFocusChanged(boolean focused) {}
    }

    private interface SubCallback extends BaseCallback {
        void abstractMethod(boolean focused);
    }

    private static class BaseGeneric<T> {
        public void onEvent(T value) {}
        public T queryValue() { return null; }
    }

    private abstract static class AbstractQueries {
        public abstract boolean hasWindowFocus();
    }

    private static class ConcreteGeneric extends BaseGeneric<Boolean> implements SubCallback {
        @Override public void onEvent(Boolean value) {}
        @Override public Boolean queryValue() { return Boolean.TRUE; }
        @Override public void abstractMethod(boolean focused) {}
        public static void staticMethod(boolean focused) {}
        public static boolean staticQuery() { return true; }
        public boolean concreteBooleanQuery() { return true; }
        public int concreteIntQuery() { return 0; }
    }

    @Test public void sanitizesOnlyNonFullscreenWindowingModes() {
        assertFalse(ForegroundStatePolicy.isNonFullscreenWindowingMode(0));
        assertFalse(ForegroundStatePolicy.isNonFullscreenWindowingMode(1));
        assertEquals(0, ForegroundStatePolicy.sanitizeWindowingMode(0));
        assertEquals(1, ForegroundStatePolicy.sanitizeWindowingMode(1));

        for (int mode : new int[] {2, 5, 6, 100, 102, 106, 120}) {
            assertTrue("mode=" + mode, ForegroundStatePolicy.isNonFullscreenWindowingMode(mode));
            assertEquals(1, ForegroundStatePolicy.sanitizeWindowingMode(mode));
        }
    }

    @Test public void sanitizesConfigurationStringsAcrossAospAndOemTokens() {
        assertNull(ForegroundStatePolicy.sanitizeConfigurationText(null));
        assertEquals("", ForegroundStatePolicy.sanitizeConfigurationText(""));

        String fullscreen = "{ mBounds=Rect(0, 0 - 1080, 2400) mWindowingMode=fullscreen mAlwaysOnTop=off}";
        assertSame(fullscreen, ForegroundStatePolicy.sanitizeConfigurationText(fullscreen));

        String undefined = "{ mWindowingMode=undefined mAlwaysOnTop=undefined}";
        assertSame(undefined, ForegroundStatePolicy.sanitizeConfigurationText(undefined));

        String freeform = "{1.0 w360dp h640dp winConfig={ mBounds=Rect(100, 200 - 800, 1200) "
                + "mWindowingMode=freeform mActivityType=standard mAlwaysOnTop=on mRotation=ROTATION_0}}";
        assertEquals("{1.0 w360dp h640dp winConfig={ mBounds=Rect(100, 200 - 800, 1200) "
                + "mWindowingMode=fullscreen mActivityType=standard mAlwaysOnTop=off mRotation=ROTATION_0}}",
                ForegroundStatePolicy.sanitizeConfigurationText(freeform));

        String oemZoom = "{winConfig={ mWindowingMode=100 mAlwaysOnTop=true}, extraMode=oplus-magic-windows}";
        assertEquals("{winConfig={ mWindowingMode=fullscreen mAlwaysOnTop=false}}",
                ForegroundStatePolicy.sanitizeConfigurationText(oemZoom));

        for (String token : new String[] {
                "multi-window", "pinned", "zoom", "compact", "hw-freeform", "miui-freeform", "102", "106", "120"
        }) {
            assertEquals("{ mWindowingMode=fullscreen}",
                    ForegroundStatePolicy.sanitizeConfigurationText("{ mWindowingMode=" + token + "}"));
        }
    }

    @Test public void viewVisibilityAndResumedRespectAttachmentOwnChainLifecycleAndDetach() {
        assertEquals(0, ForegroundStatePolicy.spoofWindowVisibility(true, true, true, false, 8));
        assertEquals(8, ForegroundStatePolicy.spoofWindowVisibility(true, true, true, true, 8));
        assertEquals(4, ForegroundStatePolicy.spoofWindowVisibility(false, true, true, false, 4));
        assertEquals(8, ForegroundStatePolicy.spoofWindowVisibility(true, false, true, false, 8));
        assertEquals(8, ForegroundStatePolicy.spoofWindowVisibility(true, true, false, false, 8));

        assertTrue(ForegroundStatePolicy.spoofVisibilityAggregated(true, true, true, false, false));
        assertFalse(ForegroundStatePolicy.spoofVisibilityAggregated(true, true, true, true, false));
        assertFalse(ForegroundStatePolicy.spoofVisibilityAggregated(false, true, true, false, false));
        assertFalse(ForegroundStatePolicy.spoofVisibilityAggregated(true, false, true, false, false));
        assertFalse(ForegroundStatePolicy.spoofVisibilityAggregated(true, true, false, false, false));
        assertTrue(ForegroundStatePolicy.spoofVisibilityAggregated(false, false, false, true, true));

        assertTrue(ForegroundStatePolicy.spoofResumed(false, false, true, 0));
        assertFalse(ForegroundStatePolicy.spoofResumed(true, false, true, 0));
        assertFalse(ForegroundStatePolicy.spoofResumed(false, true, true, 0));
        assertFalse(ForegroundStatePolicy.spoofResumed(false, false, false, 0));
        assertFalse(ForegroundStatePolicy.spoofResumed(false, false, true, 4));
    }

    @Test public void clearsObscuredMotionFlagsWithoutTouchingOtherFlags() {
        assertFalse(ForegroundStatePolicy.hasObscuredFlags(0));
        assertFalse(ForegroundStatePolicy.hasObscuredFlags(0x104));
        assertTrue(ForegroundStatePolicy.hasObscuredFlags(0x1));
        assertTrue(ForegroundStatePolicy.hasObscuredFlags(0x2));
        assertEquals(0x104, ForegroundStatePolicy.clearObscuredFlags(0x104 | 0x1 | 0x2));
        assertEquals(0x80000000, ForegroundStatePolicy.clearObscuredFlags(0x80000000 | 0x2));
    }

    @Test public void filtersTrustedPresentationAndWindowIdMessages() {
        assertFalse(ForegroundStatePolicy.hasOutOfTrustedIds(null));
        assertFalse(ForegroundStatePolicy.hasOutOfTrustedIds(new int[0]));
        assertTrue(ForegroundStatePolicy.hasOutOfTrustedIds(new int[] {7}));

        assertTrue(ForegroundStatePolicy.shouldDropWindowIdMessage(2, false));
        assertFalse(ForegroundStatePolicy.shouldDropWindowIdMessage(2, true));
        assertFalse(ForegroundStatePolicy.shouldDropWindowIdMessage(1, false));
    }

    @Test public void matchesOwnProcessAcrossSiblingUidAndOwnTasks() {
        assertTrue(ForegroundStatePolicy.matchesAppProcess(100, 10050, 100, 10050));
        assertTrue(ForegroundStatePolicy.matchesAppProcess(200, 10050, 100, 10050));
        assertFalse(ForegroundStatePolicy.matchesAppProcess(200, 10051, 100, 10050));

        assertTrue(ForegroundStatePolicy.matchesAppTask("com.example.app", 10050, "com.example.app", null, 0));
        assertTrue(ForegroundStatePolicy.matchesAppTask("com.example.app", 10050, null, "com.example.app", 0));
        assertTrue(ForegroundStatePolicy.matchesAppTask("com.example.app", 10050, "other.pkg", "other.pkg", 10050));
        assertFalse(ForegroundStatePolicy.matchesAppTask("com.example.app", 10050, "other.pkg", "other.pkg", 10051));

        assertEquals(10050, ForegroundStatePolicy.resolveTaskUid(0, 10050));
        assertEquals(10050, ForegroundStatePolicy.resolveTaskUid(-1, 10050));
        assertEquals(10050, ForegroundStatePolicy.resolveTaskUid(null, 10050));
        assertEquals(10050, ForegroundStatePolicy.resolveTaskUid(10050, 10099));
        assertEquals(-1, ForegroundStatePolicy.resolveTaskUid(0, 0));
        assertEquals(-1, ForegroundStatePolicy.resolveTaskUid(null, null));
    }

    @Test public void hierarchyWalksInterfacesSkipsProxyAndFiltersBridgeAndAbstractMethods() throws Exception {
        List<Class<?>> hierarchy = ForegroundStatePolicy.collectHierarchy(ConcreteGeneric.class);
        assertTrue(hierarchy.contains(ConcreteGeneric.class));
        assertTrue(hierarchy.contains(BaseGeneric.class));
        assertTrue(hierarchy.contains(SubCallback.class));
        assertTrue(hierarchy.contains(BaseCallback.class));
        assertFalse(hierarchy.contains(Object.class));

        Method defaultMethod = BaseCallback.class.getDeclaredMethod("onWindowFocusChanged", boolean.class);
        assertTrue(ForegroundStatePolicy.isHookableCallbackMethod(defaultMethod));

        Method abstractMethod = SubCallback.class.getDeclaredMethod("abstractMethod", boolean.class);
        assertFalse(ForegroundStatePolicy.isHookableCallbackMethod(abstractMethod));

        Method staticMethod = ConcreteGeneric.class.getDeclaredMethod("staticMethod", boolean.class);
        assertFalse(ForegroundStatePolicy.isHookableCallbackMethod(staticMethod));

        Method bridgeMethod = ConcreteGeneric.class.getDeclaredMethod("onEvent", Object.class);
        assertTrue(bridgeMethod.isBridge());
        assertFalse(ForegroundStatePolicy.isHookableCallbackMethod(bridgeMethod));

        InvocationHandler lambdaHandler = (proxy, method, args) -> null;
        Object proxy = Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {BaseCallback.class}, lambdaHandler);
        assertTrue(Proxy.isProxyClass(proxy.getClass()));
        assertTrue(ForegroundStatePolicy.collectHierarchy(proxy.getClass()).isEmpty());

        Method invoke = lambdaHandler.getClass().getDeclaredMethod("invoke", Object.class, Method.class, Object[].class);
        assertTrue(ForegroundStatePolicy.isHookableInvocationHandlerMethod(invoke));
    }

    @Test public void identifiesDelegatingWindowCallbackWrappers() {
        assertTrue(ForegroundStatePolicy.isDelegatingWindowCallback(true, false, false));
        assertFalse(ForegroundStatePolicy.isDelegatingWindowCallback(true, true, false));
        assertFalse(ForegroundStatePolicy.isDelegatingWindowCallback(true, false, true));
        assertFalse(ForegroundStatePolicy.isDelegatingWindowCallback(false, false, false));
    }

    @Test public void bootClassLoaderProxyUnwrapsToAppInvocationHandlerClass() {
        InvocationHandler appHandler = new InvocationHandler() {
            @Override public Object invoke(Object proxy, Method method, Object[] args) { return null; }
        };
        Object bootProxy = Proxy.newProxyInstance(Object.class.getClassLoader(),
                new Class<?>[] {Runnable.class}, appHandler);
        assertTrue(Proxy.isProxyClass(bootProxy.getClass()));
        assertSame(Object.class.getClassLoader(), bootProxy.getClass().getClassLoader());
        Class<?> effective = ForegroundStatePolicy.effectiveReceiverClass(bootProxy);
        assertSame(appHandler.getClass(), effective);
        assertNotSame(Object.class.getClassLoader(), effective.getClassLoader());

        assertSame(ConcreteGeneric.class, ForegroundStatePolicy.effectiveReceiverClass(new ConcreteGeneric()));
        assertNull(ForegroundStatePolicy.effectiveReceiverClass(null));
    }

    @Test public void queryMethodFilterRejectsAbstractStaticBridgeAndWrongReturnTypes() throws Exception {
        assertTrue(ForegroundStatePolicy.isHookableQueryMethod(
                ConcreteGeneric.class.getDeclaredMethod("concreteBooleanQuery"), boolean.class));
        assertFalse(ForegroundStatePolicy.isHookableQueryMethod(
                ConcreteGeneric.class.getDeclaredMethod("concreteBooleanQuery"), int.class));
        assertTrue(ForegroundStatePolicy.isHookableQueryMethod(
                ConcreteGeneric.class.getDeclaredMethod("concreteIntQuery"), int.class));
        assertFalse(ForegroundStatePolicy.isHookableQueryMethod(
                AbstractQueries.class.getDeclaredMethod("hasWindowFocus"), boolean.class));
        assertFalse(ForegroundStatePolicy.isHookableQueryMethod(
                ConcreteGeneric.class.getDeclaredMethod("staticQuery"), boolean.class));
        Method bridgeQuery = ConcreteGeneric.class.getDeclaredMethod("queryValue");
        // Verify bridge method (return type Object) is rejected even when expectedReturnType matches Object.
        Method objectBridge = null;
        for (Method m : ConcreteGeneric.class.getDeclaredMethods()) {
            if ("queryValue".equals(m.getName()) && m.isBridge()) objectBridge = m;
        }
        assertNotNull(objectBridge);
        assertFalse(ForegroundStatePolicy.isHookableQueryMethod(objectBridge, Object.class));
        assertTrue(ForegroundStatePolicy.isHookableQueryMethod(bridgeQuery, Boolean.class));
    }
}
