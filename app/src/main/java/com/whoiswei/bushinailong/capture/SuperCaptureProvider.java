package com.whoiswei.bushinailong.capture;

import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.RemoteException;
import android.provider.OpenableColumns;
import android.provider.Settings;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;
import com.whoiswei.bushinailong.BuildConfig;
import com.whoiswei.bushinailong.R;
import com.whoiswei.bushinailong.config.RuleStore;

/** System service streams a private PNG; the module UID owns the clipboard URI grants. */
public final class SuperCaptureProvider extends ContentProvider {
    public static final String AUTHORITY = "com.whoiswei.bushinailong.supercapture";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);
    private CaptureStore captures;
    private RuleStore rules;
    private int ownerUid;

    @Override public boolean onCreate() {
        Context context = getContext();
        if (context == null) return false;
        ownerUid = context.getApplicationInfo().uid;
        rules = new RuleStore(context);
        try { captures = new CaptureStore(new File(context.getCacheDir(), "super-captures")); }
        catch (IOException error) { android.util.Log.e("BushiNailong", "Capture cache unavailable", error); return false; }
        return true;
    }

    private void writer() {
        int caller = Binder.getCallingUid();
        if (caller != 1000 && caller != ownerUid) throw new SecurityException("Only system or module may publish a capture");
    }

    private void selected(String pkg, int uid) {
        if (!SuperCapturePolicy.selected(rules.get(pkg == null ? "" : pkg), pkg, uid)) {
            throw new SecurityException("Capture owner is not selected");
        }
        String[] owners = getContext().getPackageManager().getPackagesForUid(uid);
        if (owners != null) for (String owner : owners) if (pkg.equals(owner)) return;
        throw new SecurityException("Capture owner UID mismatch");
    }

    private void selected(CaptureStore.Entry entry) {
        selected(entry.pkg(), entry.uid());
        if (entry.revision() != rules.captureRevision(entry.pkg())) throw new SecurityException("Capture rule revision changed");
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        writer();
        Bundle result = new Bundle();
        try {
            if ("begin".equals(method)) {
                int uid = extras == null ? -1 : extras.getInt("uid", -1);
                CaptureStore.Entry entry;
                synchronized (RuleStore.publicationLock()) {
                    selected(arg, uid);
                    entry = captures.begin(arg, uid, System.currentTimeMillis(), rules.captureRevision(arg));
                }
                result.putString("token", entry.token());
                result.putString("uri", URI.buildUpon().appendPath("pending").appendPath(entry.token()).build().toString());
                result.putInt("publisherUid", ownerUid);
                return result;
            }
            if ("abort".equals(method)) { captures.abort(arg); return result; }
            if ("status".equals(method)) {
                int code = SuperCaptureStatus.sanitize(extras == null ? 0 : extras.getInt("code"));
                status(arg, code, extras == null ? -1 : extras.getInt("version", -1)); return result;
            }
            if ("prepare".equals(method)) {
                CaptureStore.Entry entry = captures.entry(arg);
                synchronized (RuleStore.publicationLock()) { selected(entry); }
                captures.commit(arg); // PNG/CRC/disk work finishes before the final foreground checks.
                result.putBoolean("prepared", true); return result;
            }
            if ("publish".equals(method)) return publish(arg, extras == null ? null : extras.getBinder("authority"));
            throw new UnsupportedOperationException(method);
        } catch (IOException error) { throw new IllegalStateException("Super capture publication failed", error); }
    }

    private Bundle publish(String token, IBinder authority) throws IOException {
        if (authority == null) throw new SecurityException("Missing system publication authority");
        CaptureStore.Entry entry = captures.entry(token);
        captures.image(token);
        Bundle result = new Bundle();
        Uri image = URI.buildUpon().appendPath("image").appendPath(token).build();
        long identity = Binder.clearCallingIdentity();
        boolean reserved = false, requested = false, rejected = false;
        try {
            ClipboardManager clipboard = getContext().getSystemService(ClipboardManager.class);
            AppOpsManager appOps = getContext().getSystemService(AppOpsManager.class);
            if (clipboard == null || appOps == null) throw new IOException("Clipboard unavailable");
            ClipData clip = ClipData.newUri(getContext().getContentResolver(), getContext().getString(R.string.super_capture), image);
            PersistableBundle sensitive = new PersistableBundle();
            sensitive.putBoolean("android.content.extra.IS_SENSITIVE", true);
            sensitive.putBoolean("com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY", true);
            clip.getDescription().setExtras(sensitive);
            // Persist a conservative hold BEFORE the final checks, so a lost reply cannot break a live URI.
            captures.reservePublication(token); reserved = true;
            synchronized (RuleStore.publicationLock()) {
                selected(entry);
                if (!unlocked()) { result.putBoolean("stale", true); rejected = true; }
                else if (appOps.unsafeCheckOpNoThrow("android:write_clipboard", ownerUid, getContext().getPackageName())
                        != AppOpsManager.MODE_ALLOWED) throw new SecurityException("Clipboard write denied");
                else {
                    try {
                        if (!CapturePublication.authorize(authority)) { result.putBoolean("stale", true); rejected = true; }
                        else {
                            RuntimeException writeError = null;
                            requested = true;
                            try { clipboard.setPrimaryClip(clip); }
                            catch (RuntimeException error) { writeError = error; }
                            int outcome = CapturePublication.outcome(authority);
                            rejected = outcome == PublicationReceipt.REJECTED;
                            if (outcome == PublicationReceipt.COPIED) result.putBoolean("copied", true);
                            else if (rejected) result.putBoolean("stale", true);
                            else result.putBoolean("unconfirmed", true);
                            if (writeError != null) android.util.Log.w("BushiNailong", "Clipboard request returned an error", writeError);
                        }
                    } catch (RemoteException error) {
                        if (!requested) throw new IOException("System publication authority unavailable", error);
                        result.putBoolean("unconfirmed", true);
                        android.util.Log.w("BushiNailong", "System clipboard receipt unavailable", error);
                    }
                }
            }
            if (result.getBoolean("copied")) {
                try { captures.markCopied(token); }
                catch (IOException error) { android.util.Log.w("BushiNailong", "Could not persist active clipboard token", error); }
                status(entry.pkg(), SuperCaptureStatus.COPIED);
            } else status(entry.pkg(), result.getBoolean("stale") ? SuperCaptureStatus.STALE : SuperCaptureStatus.UNCONFIRMED);
            return result;
        } finally {
            if (reserved && (!requested || rejected)) {
                try { captures.rejectPublication(token); }
                catch (IOException error) { android.util.Log.w("BushiNailong", "Could not release rejected publication", error); }
            }
            Binder.restoreCallingIdentity(identity);
        }
    }

    private boolean unlocked() {
        KeyguardManager keyguard = getContext().getSystemService(KeyguardManager.class);
        PowerManager power = getContext().getSystemService(PowerManager.class);
        return keyguard != null && power != null && power.isInteractive()
                && !keyguard.isDeviceLocked() && !keyguard.isKeyguardLocked();
    }

    private void status(String pkg, int code) {
        status(pkg, code, BuildConfig.VERSION_CODE);
    }
    private void status(String pkg, int code, int runtimeVersion) {
        String key = pkg == null ? "super.system" : pkg + ".super";
        rules.runtime().edit().putInt(key + ".code", code).putLong(key + ".time", System.currentTimeMillis())
                .putInt(key + ".version", runtimeVersion)
                .putInt(key + ".boot", Settings.Global.getInt(getContext().getContentResolver(), Settings.Global.BOOT_COUNT, -1)).apply();
        // Shortcut publication is silent. Diagnostics appear only when opening the rule page.
    }

    private String token(Uri uri, String kind) throws FileNotFoundException {
        List<String> path = uri.getPathSegments();
        if (!"content".equals(uri.getScheme()) || !AUTHORITY.equals(uri.getAuthority()) || path.size() != 2
                || !kind.equals(path.get(0)) || !path.get(1).matches("[a-f0-9]{32}")) {
            throw new FileNotFoundException("Invalid capture URI");
        }
        return path.get(1);
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        try {
            if ("w".equals(mode)) {
                writer(); String token = token(uri, "pending"); CaptureStore.Entry entry = captures.entry(token);
                selected(entry.pkg(), entry.uid());
                return ParcelFileDescriptor.open(captures.pending(token), ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_TRUNCATE);
            }
            if (!"r".equals(mode)) throw new FileNotFoundException("Only image read or pending write allowed");
            return ParcelFileDescriptor.open(captures.image(token(uri, "image")), ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException error) { throw new FileNotFoundException(error.getMessage()); }
    }

    @Override public String getType(Uri uri) {
        try { captures.image(token(uri, "image")); return "image/png"; }
        catch (IOException ignored) { return null; }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String order) {
        try {
            File image = captures.image(token(uri, "image"));
            String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
            MatrixCursor cursor = new MatrixCursor(columns); Object[] row = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) row[i] = "super-screenshot.png";
                else if (OpenableColumns.SIZE.equals(columns[i])) row[i] = image.length();
                else throw new IllegalArgumentException("Unsupported image column");
            }
            cursor.addRow(row); return cursor;
        } catch (IOException error) { throw new IllegalStateException("Capture image unavailable", error); }
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new SecurityException("Read-grant provider"); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new SecurityException("Read-grant provider"); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new SecurityException("Read-grant provider"); }
}
