package com.whoiswei.bushinailong.hook;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Reflection used only by the injected module; independent of legacy framework helpers. */
final class Reflect {
    private record Key(Class<?> owner, String name, List<Class<?>> args, boolean isStatic) {}
    private record FieldKey(Class<?> owner, String name) {}
    private static final Map<Key, Executable> MEMBERS = new ConcurrentHashMap<>();
    private static final Map<FieldKey, Field> FIELDS = new ConcurrentHashMap<>();
    private static final Map<FieldKey, Optional<Field>> OPTIONAL_FIELDS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Class<?>> BOXES = Map.of(boolean.class, Boolean.class,
            byte.class, Byte.class, char.class, Character.class, short.class, Short.class,
            int.class, Integer.class, long.class, Long.class, float.class, Float.class, double.class, Double.class);
    private Reflect() {}

    static Class<?> findClass(String name, ClassLoader loader) {
        try { return Class.forName(name, false, loader); }
        catch (ClassNotFoundException e) { throw new IllegalArgumentException(name, e); }
    }
    static Class<?> findClassIfExists(String name, ClassLoader loader) {
        if (name == null || name.isEmpty()) return null;
        try { return Class.forName(name, false, loader); }
        catch (ClassNotFoundException | LinkageError | RuntimeException e) { return null; }
    }
    static Field findFieldIfExists(Class<?> owner, String name) {
        if (owner == null || name == null || name.isEmpty()) return null;
        return OPTIONAL_FIELDS.computeIfAbsent(new FieldKey(owner, name), key -> {
            for (Class<?> current = key.owner(); current != null; current = current.getSuperclass()) {
                try {
                    Field found = current.getDeclaredField(name);
                    found.setAccessible(true);
                    return Optional.of(found);
                } catch (NoSuchFieldException ignored) {
                } catch (LinkageError | RuntimeException ignored) {
                    return Optional.empty();
                }
            }
            return Optional.empty();
        }).orElse(null);
    }
    static Object getFieldIfExists(Object target, String name) {
        if (target == null) return null;
        Field found = findFieldIfExists(target.getClass(), name);
        if (found == null) return null;
        try { return found.get(target); }
        catch (IllegalAccessException | RuntimeException e) { return null; }
    }
    static boolean setFieldIfExists(Object target, String name, Object value) {
        if (target == null) return false;
        Field found = findFieldIfExists(target.getClass(), name);
        if (found == null) return false;
        try { found.set(target, value); return true; }
        catch (IllegalAccessException | RuntimeException e) { return false; }
    }
    static Object getObjectField(Object object, String name) {
        try { return field(object, name).get(object); }
        catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }
    static void setObjectField(Object object, String name, Object value) {
        try { field(object, name).set(object, value); }
        catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }
    private static Field field(Object object, String name) {
        return FIELDS.computeIfAbsent(new FieldKey(object.getClass(), name), key -> {
            for (Class<?> current = key.owner(); current != null; current = current.getSuperclass()) {
                try {
                    Field found = current.getDeclaredField(name);
                    found.setAccessible(true);
                    return found;
                } catch (NoSuchFieldException ignored) { }
            }
            throw new IllegalArgumentException("No field " + key);
        });
    }
    static long getLongField(Object target, String name) { return ((Number) getObjectField(target, name)).longValue(); }
    static int getIntField(Object target, String name) { return ((Number) getObjectField(target, name)).intValue(); }

    static Object callMethod(Object target, String name, Object... args) {
        return invoke((Method) resolve(target.getClass(), name, false, args), target, args);
    }
    static Object callStaticMethod(Class<?> type, String name, Object... args) {
        return invoke((Method) resolve(type, name, true, args), null, args);
    }
    private static Object invoke(Method method, Object target, Object[] args) {
        try { return method.invoke(target, args); }
        catch (InvocationTargetException e) { throw new IllegalStateException(method.toString(), e.getCause()); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(method.toString(), e); }
    }
    static Object newInstance(Class<?> type, Object... args) {
        Constructor<?> constructor = (Constructor<?>) resolve(type, "<init>", false, args);
        try { return constructor.newInstance(args); }
        catch (InvocationTargetException e) { throw new IllegalStateException(constructor.toString(), e.getCause()); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(constructor.toString(), e); }
    }
    static Method exactMethod(Class<?> type, String name, Class<?>... params) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, params);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) { }
        }
        throw new IllegalArgumentException("No method " + type.getName() + "." + name);
    }
    private static Executable resolve(Class<?> type, String name, boolean isStatic, Object[] args) {
        List<Class<?>> signature = Arrays.stream(args).map(v -> v == null ? Void.class : v.getClass()).collect(java.util.stream.Collectors.toList());
        return MEMBERS.computeIfAbsent(new Key(type, name, signature, isStatic), key -> {
            List<Executable> candidates = new ArrayList<>();
            if (name.equals("<init>")) candidates.addAll(Arrays.asList(type.getDeclaredConstructors()));
            else for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                for (Method method : current.getDeclaredMethods()) {
                    if (method.getName().equals(name) && Modifier.isStatic(method.getModifiers()) == isStatic
                            && !method.isBridge()) candidates.add(method);
                }
            }
            Executable best = null;
            int bestScore = Integer.MAX_VALUE;
            boolean ambiguous = false;
            for (Executable candidate : candidates) {
                Class<?>[] params = candidate.getParameterTypes();
                if (params.length != args.length) continue;
                int score = 0;
                for (int i = 0; i < args.length; i++) {
                    int cost = conversion(params[i], args[i]);
                    if (cost < 0) { score = -1; break; }
                    score += cost;
                }
                if (score < 0) continue;
                if (score < bestScore) { best = candidate; bestScore = score; ambiguous = false; }
                else if (score == bestScore && best != null) {
                    if (Arrays.equals(params, best.getParameterTypes())) continue; // subclass first
                    if (moreSpecific(params, best.getParameterTypes())) { best = candidate; ambiguous = false; }
                    else if (!moreSpecific(best.getParameterTypes(), params)) ambiguous = true;
                }
            }
            if (best == null || ambiguous) throw new IllegalArgumentException(
                    (ambiguous ? "Ambiguous " : "No compatible ") + type.getName() + "." + name + signature);
            best.setAccessible(true);
            return best;
        });
    }
    private static boolean moreSpecific(Class<?>[] first, Class<?>[] second) {
        boolean strict = false;
        for (int i = 0; i < first.length; i++) {
            if (!second[i].isAssignableFrom(first[i])) return false;
            strict |= first[i] != second[i];
        }
        return strict;
    }
    private static int conversion(Class<?> expected, Object value) {
        if (value == null) return expected.isPrimitive() ? -1 : 20;
        Class<?> actual = value.getClass();
        if (expected == actual) return 0;
        if (!expected.isPrimitive()) return expected.isAssignableFrom(actual) ? 10 : -1;
        if (BOXES.get(expected) == actual) return 1;
        String path = actual == Byte.class ? "SIJFD" : actual == Short.class || actual == Character.class
                ? "IJFD" : actual == Integer.class ? "JFD" : actual == Long.class ? "FD"
                : actual == Float.class ? "D" : "";
        char wanted = expected == short.class ? 'S' : expected == int.class ? 'I'
                : expected == long.class ? 'J' : expected == float.class ? 'F' : expected == double.class ? 'D' : '-';
        int rank = path.indexOf(wanted);
        return rank < 0 ? -1 : 2 + rank;
    }
}
