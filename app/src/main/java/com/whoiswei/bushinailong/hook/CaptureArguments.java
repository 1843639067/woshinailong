package com.whoiswei.bushinailong.hook;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.concurrent.locks.ReentrantLock;

/** Native exclusion arrays retain the caller's exclusions and never change its input array. */
final class CaptureArguments implements AutoCloseable {
    // Android 12's int-returning capture call only marshals/enqueues a request. Do not
    // hold this lock across a synchronous screenshot wait or while acquiring the WMS lock.
    private static final ReentrantLock LEGACY_LOCK = new ReentrantLock();
    private final Object args;
    private final Field field;
    private final Object original;

    static long[] append(long[] original, long[] additions) {
        int length = original == null ? 0 : original.length;
        long[] merged = original == null ? new long[additions.length]
                : Arrays.copyOf(original, length + additions.length);
        System.arraycopy(additions, 0, merged, length, additions.length);
        return merged;
    }

    CaptureArguments(Object args, long[] additions) throws ReflectiveOperationException {
        this.args = args;
        field = args.getClass().getDeclaredField("mNativeExcludeLayers");
        field.setAccessible(true);
        LEGACY_LOCK.lock();
        try {
            original = field.get(args);
            field.set(args, append((long[]) original, additions));
        } catch (ReflectiveOperationException | RuntimeException error) {
            LEGACY_LOCK.unlock();
            throw error;
        }
    }

    @Override public void close() {
        try {
            field.set(args, original);
        } catch (IllegalAccessException error) {
            throw new IllegalStateException("Could not restore capture arguments", error);
        } finally {
            LEGACY_LOCK.unlock();
        }
    }
}
