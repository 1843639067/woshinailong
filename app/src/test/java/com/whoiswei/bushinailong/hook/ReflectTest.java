package com.whoiswei.bushinailong.hook;

import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ReflectTest {
    private static class Parent {
        private final long hidden = 42;
        private String inherited() { return "parent"; }
    }
    private static final class Target extends Parent {
        private String label;
        private Target() { label = "empty"; }
        private Target(String value) { label = value; }
        private String choose(Object v) { return "object"; }
        private String choose(CharSequence v) { return "sequence"; }
        private String choose(String v) { return "string"; }
        private String ambiguous(String v) { return "string"; }
        private String ambiguous(Integer v) { return "integer"; }
        private String number(long value) { return "long"; }
        private String number(float value) { return "float"; }
        private String consume(Consumer<Object> value) { value.accept(this); return "consumer"; }
        private static String stat(int v) { return "static:" + v; }
        private void fail() { throw new UnsupportedOperationException("original"); }
    }

    @Test public void readsInheritedPrivateMembers() {
        Target target = new Target();
        assertEquals(42, Reflect.getLongField(target, "hidden"));
        assertEquals("parent", Reflect.callMethod(target, "inherited"));
    }
    @Test public void restoresPrivateCallbackStateUsingTheSameFieldLookup() {
        Target target = new Target("original");
        Reflect.setObjectField(target, "label", "filtered");
        assertEquals("filtered", Reflect.getObjectField(target, "label"));
        Reflect.setObjectField(target, "label", "original");
        assertEquals("original", Reflect.getObjectField(target, "label"));
    }
    @Test public void picksMostSpecificReferenceAndNullOverloads() {
        Target target = new Target();
        assertEquals("string", Reflect.callMethod(target, "choose", "x"));
        assertEquals("string", Reflect.callMethod(target, "choose", new Object[]{null}));
        assertEquals("sequence", Reflect.callMethod(target, "choose", new StringBuilder()));
    }
    @Test public void rejectsAmbiguousNullInsteadOfCallingAnArbitraryMethod() {
        assertThrows(IllegalArgumentException.class, () -> Reflect.callMethod(new Target(), "ambiguous", new Object[]{null}));
    }
    @Test public void appliesPrimitiveWideningWithoutNarrowing() {
        assertEquals("long", Reflect.callMethod(new Target(), "number", 1));
        assertEquals("float", Reflect.callMethod(new Target(), "number", 1.5f));
        assertThrows(IllegalArgumentException.class, () -> Reflect.callMethod(new Target(), "number", 1.5d));
    }
    @Test public void resolvesImplementedConsumerInterface() {
        boolean[] called = {false};
        assertEquals("consumer", Reflect.callMethod(new Target(), "consume", (Consumer<Object>) value -> called[0] = true));
        assertTrue(called[0]);
    }
    @Test public void constructsNonPublicTypesAndSeparatesStaticMethods() {
        Object target = Reflect.newInstance(Target.class, "created");
        assertEquals("created", Reflect.getObjectField(target, "label"));
        assertEquals("static:2", Reflect.callStaticMethod(Target.class, "stat", 2));
        assertThrows(IllegalArgumentException.class, () -> Reflect.callMethod(target, "stat", 2));
    }
    @Test public void preservesTheCauseOfAnInvokedFailure() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> Reflect.callMethod(new Target(), "fail"));
        assertTrue(error.getCause() instanceof UnsupportedOperationException);
        assertEquals("original", error.getCause().getMessage());
    }
    @Test public void resolvesExactInheritedMethodsAndMissingClasses() {
        assertEquals(Parent.class, Reflect.exactMethod(Target.class, "inherited").getDeclaringClass());
        assertNull(Reflect.findClassIfExists("no.such.Class", getClass().getClassLoader()));
        assertNull(Reflect.findClassIfExists(null, getClass().getClassLoader()));
        assertNull(Reflect.findClassIfExists("", getClass().getClassLoader()));
    }
    @Test public void findClassIfExistsSurvivesBrokenCustomClassLoaderRuntimeExceptions() {
        ClassLoader broken = new ClassLoader(null) {
            @Override protected Class<?> loadClass(String name, boolean resolve) {
                throw new SecurityException("plugin loader failure");
            }
        };
        assertNull(Reflect.findClassIfExists("com.plugin.DynamicView", broken));
    }
    @Test public void optionalFieldHelpersReadWriteAndIgnoreMissingFields() {
        Target target = new Target("before");
        assertNotNull(Reflect.findFieldIfExists(Target.class, "hidden"));
        assertEquals(42L, Reflect.getFieldIfExists(target, "hidden"));
        assertTrue(Reflect.setFieldIfExists(target, "label", "after"));
        assertEquals("after", Reflect.getFieldIfExists(target, "label"));
        assertNull(Reflect.findFieldIfExists(Target.class, "doesNotExist"));
        assertNull(Reflect.getFieldIfExists(target, "doesNotExist"));
        assertFalse(Reflect.setFieldIfExists(target, "doesNotExist", 123));
        assertFalse(Reflect.setFieldIfExists(null, "label", "x"));
    }
}
