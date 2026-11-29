package com.whoiswei.bushinailong.hook;

import android.app.AppOpsManager;
import android.content.ClipData;
import android.net.Uri;
import android.os.Binder;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import com.whoiswei.bushinailong.capture.CapturePublication;
import com.whoiswei.bushinailong.capture.PublicationReceipt;

/** Final real-foreground guard and receipt at the system clipboard's serialized mutation boundary. */
final class SuperClipboardPublication {
    private static final Map<Uri, Publication> PENDING = new ConcurrentHashMap<>();
    private static final ThreadLocal<Frame> ACTIVE = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> QUIET_BROADCAST = new ThreadLocal<>();
    private static volatile boolean healthy;
    private SuperClipboardPublication() {}
    static boolean supported() { return healthy; }

    static boolean install(ClassLoader loader) {
        try {
            Class<?> owner = Reflect.findClass("com.android.server.clipboard.ClipboardService", loader);
            Method mutation = null, broadcast = null, revoke = null, grant = null;
            for (Method method : owner.getDeclaredMethods()) {
                Class<?>[] types = method.getParameterTypes();
                if (method.getName().equals("setPrimaryClipInternalNoClassifyLocked") && types.length >= 3
                        && types[1] == ClipData.class && types[2] == int.class && method.getReturnType() == void.class) {
                    if (mutation != null) throw new IllegalStateException("Ambiguous clipboard mutation boundary");
                    if (types[0].getDeclaredField("primaryClip").getType() != ClipData.class
                            || types[0].getDeclaredField("primaryClipUid").getType() != int.class) {
                        throw new IllegalStateException("Unsupported clipboard record shape");
                    }
                    mutation = method;
                }
                if (method.getName().equals("sendClipChangedBroadcast") && types.length == 1) broadcast = method;
                if (method.getName().equals("revokeUris") && types.length == 1) revoke = method;
                if (method.getName().equals("grantItemPermission") && types.length == 4
                        && types[0] == ClipData.Item.class && types[1] == int.class
                        && types[2] == String.class && types[3] == int.class) grant = method;
            }
            if (mutation == null || broadcast == null || revoke == null || grant == null
                    || broadcast.getParameterTypes()[0] != mutation.getParameterTypes()[0]
                    || revoke.getParameterTypes()[0] != mutation.getParameterTypes()[0]) {
                throw new IllegalStateException("Clipboard mutation/notification boundary unavailable");
            }
            mutation.getParameterTypes()[0].getDeclaredField("activePermissionOwners");
            Field operation = AppOpsManager.class.getDeclaredField("OP_READ_CLIPBOARD"); operation.setAccessible(true);
            int readOperation = operation.getInt(null);
            HookTools.hook(mutation, chain -> {
                Uri image = image(chain.getArg(1)); Publication publication = image == null ? null : PENDING.get(image);
                if (publication == null) return chain.proceed();
                Object clipboard = chain.getArg(0), lock = HookTools.field(chain.getThisObject(), "mLock");
                if (!healthy || lock == null || !Thread.holdsLock(lock)
                        || ((Number) chain.getArg(2)).intValue() != publication.publisherUid || !publication.allowed()) {
                    publication.receipt.reject(); throw new SecurityException("Super capture is no longer eligible for publication");
                }
                Frame frame = new Frame(publication, clipboard); Frame previous = ACTIVE.get(); ACTIVE.set(frame);
                try { return chain.proceed(); }
                finally {
                    try {
                        publication.receipt.observe(frame.revocationChecked
                                && publication.image.equals(image(HookTools.field(clipboard, "primaryClip")))
                                && Integer.valueOf(publication.publisherUid).equals(HookTools.field(clipboard, "primaryClipUid")));
                    } catch (Throwable error) {
                        healthy = false; HookTools.logOnce("observe system clipboard capture receipt", error);
                    } finally { if (previous == null) ACTIVE.remove(); else ACTIVE.set(previous); }
                }
            });
            Method restoreGrant = grant; restoreGrant.setAccessible(true);
            HookTools.hook(revoke, chain -> {
                Frame frame = ACTIVE.get();
                Object result = chain.proceed(); // Existing URI revocation may involve Binder calls.
                if (frame == null || frame.clipboard != chain.getArg(0)) return result;
                if (!frame.publication.allowed()) {
                    frame.publication.receipt.reject();
                    restoreOldGrants(chain.getThisObject(), frame.clipboard, restoreGrant);
                    throw new SecurityException("Super capture changed during clipboard URI revocation");
                }
                // Only local clipboard assignments remain before notification, with no PNG or disk work.
                frame.revocationChecked = true; return result;
            });
            HookTools.hook(broadcast, chain -> {
                if (ACTIVE.get() == null) return chain.proceed();
                Boolean previous = QUIET_BROADCAST.get(); QUIET_BROADCAST.set(true);
                try { return chain.proceed(); }
                finally { if (previous == null) QUIET_BROADCAST.remove(); else QUIET_BROADCAST.set(previous); }
            });
            boolean notificationFilter = false;
            for (Method method : owner.getDeclaredMethods()) {
                Class<?>[] types = method.getParameterTypes();
                if (!method.getName().equals("clipboardAccessAllowed") || method.getReturnType() != boolean.class
                        || types.length < 2 || types[0] != int.class || types[1] != String.class) continue;
                HookTools.hook(method, chain -> Boolean.TRUE.equals(QUIET_BROADCAST.get())
                        && ((Number) chain.getArg(0)).intValue() == readOperation
                        && "com.android.systemui".equals(chain.getArg(1)) ? false : chain.proceed());
                notificationFilter = true;
            }
            if (!notificationFilter) throw new IllegalStateException("Clipboard preview notification filter unavailable");
            // Private mutation/notification helpers can be inlined in these callers.
            deoptimize(owner);
            Class<?> entry = Reflect.findClassIfExists(owner.getName() + "$ClipboardImpl", loader);
            if (entry == null) throw new IllegalStateException("Clipboard Binder entry unavailable");
            deoptimize(entry);
            healthy = true;
        } catch (Throwable error) { healthy = false; HookTools.logOnce("install super capture clipboard publication", error); }
        return healthy;
    }
    private static void restoreOldGrants(Object service, Object clipboard, Method grant) {
        Object old = HookTools.field(clipboard, "primaryClip"), uid = HookTools.field(clipboard, "primaryClipUid");
        Object owners = HookTools.field(clipboard, "activePermissionOwners");
        if (!(old instanceof ClipData clip) || !(uid instanceof Integer source) || !(owners instanceof Iterable<?> recipients)) return;
        for (Object recipient : recipients) {
            if (!(recipient instanceof String pkg)) continue;
            try {
                // Captures publish to the primary user's clipboard. Restore only recipients of its old clip.
                for (int i = 0; i < clip.getItemCount(); i++) grant.invoke(service, clip.getItemAt(i), source, pkg, 0);
            } catch (Throwable error) { HookTools.logOnce("restore previous clipboard URI grants", error); }
        }
    }
    private static void deoptimize(Class<?> owner) {
        for (Method method : owner.getDeclaredMethods()) {
            String name = method.getName();
            if (!(name.startsWith("setPrimaryClip") || name.equals("sendClipChangedBroadcast") || name.equals("clipboardAccessAllowed"))) continue;
            if (!HookTools.api().deoptimize(method)) throw new IllegalStateException("Clipboard caller deoptimization rejected: " + method);
        }
    }
    private static Uri image(Object value) {
        return value instanceof ClipData clip && clip.getItemCount() == 1 ? clip.getItemAt(0).getUri() : null;
    }
    static Publication register(Uri image, int publisherUid, BooleanSupplier validator) {
        if (!healthy || image == null || publisherUid <= 0 || publisherUid >= 100000 || validator == null) {
            throw new IllegalStateException("Clipboard publication observer unavailable");
        }
        Publication publication = new Publication(image, publisherUid, validator);
        if (PENDING.putIfAbsent(image, publication) != null) throw new IllegalStateException("Duplicate clipboard publication");
        return publication;
    }
    static final class Publication extends CapturePublication.Authority implements AutoCloseable {
        private final Uri image;
        private final int publisherUid;
        private final BooleanSupplier validator;
        private final PublicationReceipt receipt = new PublicationReceipt();
        private Publication(Uri image, int publisherUid, BooleanSupplier validator) {
            super(publisherUid); this.image = image; this.publisherUid = publisherUid; this.validator = validator;
        }
        private boolean valid() {
            long identity = Binder.clearCallingIdentity();
            try { return healthy && validator.getAsBoolean(); }
            catch (Throwable error) { HookTools.logOnce("validate real foreground at clipboard publication", error); return false; }
            finally { Binder.restoreCallingIdentity(identity); }
        }
        private boolean allowed() { return receipt.canWrite() && valid(); }
        @Override protected boolean authorize() {
            if (!valid()) { receipt.reject(); return false; }
            return receipt.arm();
        }
        @Override protected int outcome() { return receipt.outcome(); }
        @Override public void close() { receipt.close(); PENDING.remove(image, this); }
    }
    private static final class Frame {
        final Publication publication;
        final Object clipboard;
        boolean revocationChecked;
        Frame(Publication publication, Object clipboard) { this.publication = publication; this.clipboard = clipboard; }
    }
}
