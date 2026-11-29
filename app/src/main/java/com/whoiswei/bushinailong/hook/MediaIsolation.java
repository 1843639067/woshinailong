package com.whoiswei.bushinailong.hook;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import java.io.FileNotFoundException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface;

/** All gates are evaluated at delivery time, including observers registered before a rule change. */
final class MediaIsolation {
    private enum Visibility { VISIBLE, SCREENSHOT, UNKNOWN }
    private static final Object DROP = new Object();
    private static final ThreadLocal<Boolean> INTERNAL = new ThreadLocal<>();
    private final RuleClient client;
    private final Map<ContentObserver, Registration> mediaObservers = new WeakHashMap<>();
    private static final class Registration { int count; }

    MediaIsolation(RuleClient client) { this.client = client; }

    boolean install(ClassLoader loader) {
        XposedInterface.Hooker query = chain -> {
            if (INTERNAL.get() != null || !client.rule().hideCapture
                    || chain.getArgs().isEmpty() || !(chain.getArg(0) instanceof Uri uri)
                    || !isQuery(uri)) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            Class<?>[] parameters = ((Method) chain.getExecutable()).getParameterTypes();
            if (parameters.length > 2 && parameters[2] == Bundle.class) {
                Bundle original = (Bundle) args[2];
                Bundle filtered = original == null ? new Bundle() : new Bundle(original);
                filtered.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                        MediaSelection.excludeScreenshots(
                                filtered.getString(ContentResolver.QUERY_ARG_SQL_SELECTION)));
                args[2] = filtered;
            } else if (parameters.length > 2 && parameters[2] == String.class) {
                args[2] = MediaSelection.excludeScreenshots((String) args[2]);
            } else {
                throw new IllegalStateException("Unknown isolated media query signature");
            }
            Object result = chain.proceed(args);
            // Android 17's terminal client lambda returns CursorWrapperInner, not the Cursor interface.
            return result instanceof Cursor cursor && !(cursor instanceof ScreenshotCursor)
                    && ((Method) chain.getExecutable()).getReturnType().isAssignableFrom(ScreenshotCursor.class)
                    ? ScreenshotCursor.filter(cursor) : result;
        };
        boolean resolver = HookTools.methods(ContentResolver.class, "query", query);
        boolean provider = HookTools.methods("android.content.ContentProviderClient", loader, "query", query);
        for (String owner : new String[] {"android.content.ContentResolver", "android.content.ContentProviderClient"}) {
            XposedInterface.Hooker open = chain -> {
                if (INTERNAL.get() == null && client.rule().hideCapture && !chain.getArgs().isEmpty()
                        && chain.getArg(0) instanceof Uri uri && isQuery(uri) && readsFile(chain)
                        && visibility(uri) != Visibility.VISIBLE) {
                    throw new FileNotFoundException("Media hidden or unverifiable under screenshot isolation");
                }
                return chain.proceed();
            };
            for (String name : new String[] {"openFileDescriptor", "openAssetFileDescriptor",
                    "openTypedAssetFileDescriptor", "openFile", "openAssetFile", "openTypedAssetFile"}) {
                HookTools.methods(owner, loader, name, open);
                HookTools.deoptimizeMethods(owner, loader, name);
            }
            HookTools.deoptimizeMethods(owner, loader, "query");
            Class<?> type = Reflect.findClassIfExists(owner, loader);
            if (type != null) for (Method method : type.getDeclaredMethods()) {
                String name = method.getName();
                if (!name.startsWith("lambda$query$") && !name.startsWith("lambda$openFile$")
                        && !name.startsWith("lambda$openAssetFile$") && !name.startsWith("lambda$openTypedAssetFile$")) continue;
                try { HookTools.hook(method, name.startsWith("lambda$query$") ? query : open); }
                catch (Throwable error) { HookTools.logOnce("terminal media hook " + method, error); }
            }
        }
        boolean observer = installObservers(loader);
        HookTools.log("Screenshot media hooks: resolver=" + resolver + " provider=" + provider
                + " observer=" + observer);
        return resolver && provider && observer;
    }

    private boolean installObservers(ClassLoader loader) {
        HookTools.methods(ContentResolver.class, "registerContentObserver", chain -> {
            ContentObserver observer = observerArg(chain);
            Registration registration = null;
            if (observer != null && chain.getArg(0) instanceof Uri uri
                    && "content".equals(uri.getScheme())
                    && ScreenshotNames.isMediaObserver(uri.getAuthority(), path(uri))) {
                synchronized (mediaObservers) {
                    registration = mediaObservers.computeIfAbsent(observer, ignored -> new Registration());
                    registration.count++;
                }
            }
            try { return chain.proceed(); }
            catch (Throwable error) {
                synchronized (mediaObservers) {
                    if (registration != null && mediaObservers.get(observer) == registration
                            && --registration.count == 0) mediaObservers.remove(observer);
                }
                throw error;
            }
        });
        HookTools.methods(ContentResolver.class, "unregisterContentObserver", chain -> {
            Object result = chain.proceed();
            synchronized (mediaObservers) { mediaObservers.remove(observerArg(chain)); }
            return result;
        });
        XposedInterface.Hooker changed = chain -> {
            if (!client.rule().hideCapture) return chain.proceed();
            Object owner = chain.getThisObject();
            ContentObserver observer = owner instanceof ContentObserver value ? value
                    : (ContentObserver) HookTools.field(owner, "mContentObserver");
            Object[] args = chain.getArgs().toArray();
            Class<?>[] parameters = ((Method) chain.getExecutable()).getParameterTypes();
            for (int i = 0; i < args.length; i++) {
                if (parameters[i] != Uri.class && parameters[i] != Uri[].class
                        && !Collection.class.isAssignableFrom(parameters[i])) continue;
                Object filtered = filterNotification(args[i], observer);
                if (filtered == DROP) return null;
                args[i] = filtered;
            }
            return chain.proceed(args);
        };
        String transport = "android.database.ContentObserver$Transport";
        boolean installed = HookTools.methods(transport, loader, "onChangeEtc", changed);
        installed |= HookTools.methods(transport, loader, "onChange", changed);
        installed &= HookTools.methods(ContentObserver.class, "dispatchChange", changed);
        boolean queued = HookTools.methods(ContentObserver.class, "lambda$dispatchChange$0", changed);
        queued |= HookTools.methods(ContentObserver.class, "lambda$dispatchChange$1", changed);
        String runnable = "android.database.ContentObserver$NotificationRunnable";
        Class<?> legacy = Reflect.findClassIfExists(runnable, loader);
        if (legacy != null) queued |= HookTools.methods(legacy, "run", chain -> {
            if (!client.rule().hideCapture) return chain.proceed();
            Object task = chain.getThisObject();
            ContentObserver observer = (ContentObserver) HookTools.field(task, "this$0", "mContentObserver");
            String field = HookTools.field(task, "mUris") != null ? "mUris" : "mUri";
            Object original = HookTools.field(task, field);
            Object filtered = filterNotification(original, observer);
            if (filtered == DROP) return null;
            if (filtered == original) return chain.proceed();
            Reflect.setObjectField(task, field, filtered);
            try { return chain.proceed(); }
            finally { Reflect.setObjectField(task, field, original); }
        });
        HookTools.deoptimizeMethods("android.database.IContentObserver$Stub", loader, "onTransact");
        HookTools.deoptimizeMethods(transport, loader, "onChange");
        HookTools.deoptimizeMethods("android.database.ContentObserver", loader, "dispatchChange");
        HookTools.deoptimizeMethods("android.database.ContentObserver$$ExternalSyntheticLambda0", loader, "run");
        HookTools.deoptimizeMethods("android.database.ContentObserver$$ExternalSyntheticLambda1", loader, "run");
        return installed && queued;
    }

    private Object filterNotification(Object value, ContentObserver observer) {
        if (value == null || value instanceof Uri) return hideNotification((Uri) value, observer) ? DROP : value;
        if (value instanceof Uri[] uris) {
            List<Uri> visible = new ArrayList<>();
            for (Uri uri : uris) if (!hideNotification(uri, observer)) visible.add(uri);
            if (visible.isEmpty() && (uris.length != 0 || hideNotification(null, observer))) return DROP;
            return visible.size() == uris.length ? value : visible.toArray(new Uri[0]);
        }
        if (value instanceof Collection<?> uris) {
            List<Object> visible = new ArrayList<>();
            for (Object uri : uris) {
                if (uri != null && !(uri instanceof Uri) || !hideNotification((Uri) uri, observer)) visible.add(uri);
            }
            if (visible.isEmpty() && (!uris.isEmpty() || hideNotification(null, observer))) return DROP;
            return visible.size() == uris.size() ? value : visible;
        }
        return value;
    }

    private boolean hideNotification(Uri uri, ContentObserver observer) {
        if (uri == null) {
            synchronized (mediaObservers) { return client.rule().legacyObserver && mediaObservers.containsKey(observer); }
        }
        if (!"content".equals(uri.getScheme())) return false;
        return client.rule().legacyObserver
                ? ScreenshotNames.isMediaObserver(uri.getAuthority(), path(uri)) : isScreenshot(uri);
    }

    private static ContentObserver observerArg(XposedInterface.Chain chain) {
        for (Object value : chain.getArgs()) if (value instanceof ContentObserver observer) return observer;
        return null;
    }

    boolean isScreenshot(Uri uri) {
        if (uri == null) return false;
        if ("file".equals(uri.getScheme())) return ScreenshotNames.isScreenshot(uri.getPath());
        return isQuery(uri) && visibility(uri) == Visibility.SCREENSHOT;
    }

    private Visibility visibility(Uri uri) {
        if (!ScreenshotNames.isMediaItem(uri.getAuthority(), path(uri))) return Visibility.UNKNOWN;
        Context context = client.context();
        if (context == null) return Visibility.UNKNOWN;
        Boolean previous = INTERNAL.get();
        INTERNAL.set(true);
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[] {"_display_name", "relative_path"}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) return Visibility.UNKNOWN;
            boolean named = false;
            for (int i = 0; i < cursor.getColumnCount(); i++) {
                if (cursor.isNull(i)) continue;
                named = true;
                if (ScreenshotNames.isScreenshot(cursor.getString(i))) return Visibility.SCREENSHOT;
            }
            return named ? Visibility.VISIBLE : Visibility.UNKNOWN;
        } catch (RuntimeException error) {
            HookTools.logOnce("resolve screenshot media metadata", error);
        } finally {
            if (previous == null) INTERNAL.remove();
            else INTERNAL.set(previous);
        }
        return Visibility.UNKNOWN;
    }

    private static boolean isQuery(Uri uri) {
        return "content".equals(uri.getScheme()) && ScreenshotNames.isMediaImages(uri.getAuthority(), path(uri));
    }

    private static String path(Uri uri) { return "/" + String.join("/", uri.getPathSegments()); }

    private static boolean readsFile(XposedInterface.Chain chain) {
        if (chain.getExecutable().getName().contains("Typed")) return true;
        return chain.getArgs().size() < 2 || !(chain.getArg(1) instanceof String mode)
                || mode.contains("r") || !mode.contains("w");
    }
}
