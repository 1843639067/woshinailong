package com.whoiswei.bushinailong.hook;

import java.lang.reflect.Field;
import java.util.function.ToLongFunction;

/** Parse the real framework argument shape without treating unknown forms as trusted. */
final class PreviewArguments {
    private PreviewArguments() {}

    static boolean allows(Object args, ToLongFunction<Object> layerId) {
        if (args == null || !args.getClass().getSimpleName().equals("LayerCaptureArgs")) return false;
        try {
            if (!Boolean.TRUE.equals(read(args, "mChildrenOnly"))) return false;
            Object layer = read(args, "mLayer");
            if (layer != null) return SnapshotScope.matches(layerId.applyAsLong(layer));
            Object pointer = read(args, "mNativeLayer");
            return pointer instanceof Long value && SnapshotScope.matchesNative(value);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object read(Object object, String name) throws IllegalAccessException {
        for (Class<?> type = object.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(object);
            } catch (NoSuchFieldException ignored) { /* OEMs can inherit capture fields. */ }
        }
        return null;
    }
}
