package com.whoiswei.bushinailong.capture;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.UUID;
import java.util.zip.CRC32;

/** Private, two-phase image storage. Only committed PNGs may be shared through a read URI. */
public final class CaptureStore {
    private static final long EXPIRY = 24L * 60 * 60 * 1000, PENDING_EXPIRY = 10L * 60 * 1000;
    private static final long MAX_CACHE = 128L * 1024 * 1024;
    private final File directory;
    public record Entry(String token, String pkg, int uid, long created, boolean ready, long revision, boolean attempted) {}
    public CaptureStore(File directory) throws IOException {
        this.directory = directory.getCanonicalFile();
        if (!this.directory.isDirectory() && !this.directory.mkdirs()) throw new IOException("Capture cache unavailable");
    }

    public synchronized Entry begin(String pkg, int uid, long now) throws IOException {
        return begin(pkg, uid, now, 0);
    }
    public synchronized Entry begin(String pkg, int uid, long now, long revision) throws IOException {
        if (pkg == null || pkg.isEmpty() || uid < 0 || now < 0 || revision < 0) throw new IOException("Invalid capture owner");
        prune(now);
        long size = 0;
        File[] files = directory.listFiles();
        if (files == null) throw new IOException("Capture cache cannot be enumerated");
        for (File file : files) if (file.isFile()) size += file.length();
        if (size >= MAX_CACHE) throw new IOException("Capture cache full");
        String token = UUID.randomUUID().toString().replace("-", "");
        Entry entry = new Entry(token, pkg, uid, now, false, revision, false);
        if (!file(token, ".part").createNewFile()) throw new IOException("Capture token collision");
        try { save(entry); }
        catch (IOException error) { Files.deleteIfExists(file(token, ".part").toPath()); throw error; }
        return entry;
    }

    public synchronized Entry entry(String token) throws IOException {
        File metadata = file(token, ".meta");
        if (!metadata.isFile() || metadata.length() > 4096) throw new IOException("Capture not found");
        Properties values = new Properties();
        try (FileInputStream input = new FileInputStream(metadata)) { values.load(input); }
        try {
            String pkg = values.getProperty("pkg");
            int uid = Integer.parseInt(values.getProperty("uid"));
            long time = Long.parseLong(values.getProperty("created"));
            String state = values.getProperty("ready");
            long revision = Long.parseLong(values.getProperty("revision", "0"));
            String attempted = values.getProperty("attempted", "false");
            if (pkg == null || pkg.isEmpty() || uid < 0 || time < 0 || revision < 0
                    || !("true".equals(state) || "false".equals(state))
                    || !("true".equals(attempted) || "false".equals(attempted))) {
                throw new IOException("Invalid capture metadata");
            }
            return new Entry(token, pkg, uid, time, Boolean.parseBoolean(state), revision, Boolean.parseBoolean(attempted));
        } catch (NumberFormatException | NullPointerException error) { throw new IOException("Invalid capture metadata", error); }
    }

    public synchronized File pending(String token) throws IOException {
        if (entry(token).ready()) throw new IOException("Capture already committed");
        File file = file(token, ".part");
        if (!file.isFile()) throw new IOException("Pending capture missing");
        return file;
    }

    public synchronized File image(String token) throws IOException {
        if (!entry(token).ready()) throw new IOException("Capture is not committed");
        File file = file(token, ".png");
        if (!file.isFile()) throw new IOException("Capture image missing");
        return file;
    }

    public synchronized File commit(String token) throws IOException {
        Entry entry = entry(token);
        File source = pending(token);
        validatePng(source);
        File destination = file(token, ".png");
        if (destination.exists()) throw new IOException("Capture destination exists");
        Files.move(source.toPath(), destination.toPath());
        save(new Entry(token, entry.pkg(), entry.uid(), entry.created(), true, entry.revision(), false));
        return destination;
    }

    public synchronized void reservePublication(String token) throws IOException {
        image(token); Entry entry = entry(token);
        if (entry.attempted()) throw new IOException("Capture publication already attempted");
        save(new Entry(token, entry.pkg(), entry.uid(), entry.created(), true, entry.revision(), true));
    }
    public synchronized void rejectPublication(String token) throws IOException {
        Entry entry = entry(token);
        save(new Entry(token, entry.pkg(), entry.uid(), entry.created(), entry.ready(), entry.revision(), false));
    }

    public synchronized void markCopied(String token) throws IOException {
        image(token); Entry entry = entry(token);
        if (!entry.attempted()) save(new Entry(token, entry.pkg(), entry.uid(), entry.created(), true, entry.revision(), true));
        try (FileOutputStream output = new FileOutputStream(new File(directory, "active"))) {
            output.write(token.getBytes(StandardCharsets.US_ASCII)); output.getFD().sync();
        }
    }

    public synchronized void abort(String token) throws IOException {
        // Validate before deleting. A request cannot choose another path or escape this directory.
        file(token, ".meta");
        Entry entry = null;
        try { entry = entry(token); } catch (IOException ignored) { /* Remove incomplete private staging. */ }
        // A lost Binder reply must never delete a PNG which may already be on the clipboard.
        if (entry != null && entry.ready() && entry.attempted()) return;
        discard(token);
    }
    private void discard(String token) throws IOException {
        for (String suffix : new String[]{".part", ".png", ".meta", ".meta.new"}) Files.deleteIfExists(file(token, suffix).toPath());
    }

    private File file(String token, String suffix) throws IOException {
        if (token == null || !token.matches("[a-f0-9]{32}")) throw new IOException("Invalid capture token");
        File file = new File(directory, token + suffix).getCanonicalFile();
        if (!directory.equals(file.getParentFile())) throw new IOException("Capture path escaped cache");
        return file;
    }

    private void save(Entry entry) throws IOException {
        Properties values = new Properties();
        values.setProperty("pkg", entry.pkg()); values.setProperty("uid", Integer.toString(entry.uid()));
        values.setProperty("created", Long.toString(entry.created())); values.setProperty("ready", Boolean.toString(entry.ready()));
        values.setProperty("revision", Long.toString(entry.revision())); values.setProperty("attempted", Boolean.toString(entry.attempted()));
        File temporary = file(entry.token(), ".meta.new");
        try (FileOutputStream output = new FileOutputStream(temporary)) { values.store(output, null); output.getFD().sync(); }
        Files.move(temporary.toPath(), file(entry.token(), ".meta").toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private void prune(long now) throws IOException {
        String active = "";
        File activeFile = new File(directory, "active");
        if (activeFile.isFile() && activeFile.length() == 32) {
            byte[] token = new byte[32];
            try (DataInputStream input = new DataInputStream(new FileInputStream(activeFile))) { input.readFully(token); }
            active = new String(token, StandardCharsets.US_ASCII);
        }
        File[] files = directory.listFiles();
        if (files == null) return;
        for (File metadata : files) {
            if (!metadata.getName().matches("[a-f0-9]{32}\\.meta")) continue;
            String token = metadata.getName().substring(0, 32);
            Entry entry;
            try { entry = entry(token); } catch (IOException ignored) { continue; }
            if (!token.equals(active) && now >= entry.created()
                    && now - entry.created() > (entry.ready() ? EXPIRY : PENDING_EXPIRY)) discard(token);
        }
    }

    public static void validatePng(File file) throws IOException {
        long length = file.length();
        if (length < 57 || length > SuperCaptureStatus.MAX_BYTES) throw new IOException("Invalid PNG size");
        try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
            if (input.readLong() != 0x89504e470d0a1a0aL) throw new IOException("Not a PNG");
            long remaining = length - 8;
            boolean header = false, pixels = false, end = false;
            byte[] scratch = new byte[8192];
            while (remaining >= 12) {
                int size = input.readInt();
                byte[] type = new byte[4]; input.readFully(type);
                if (size < 0 || size > remaining - 12) throw new IOException("Invalid PNG chunk length");
                String name = new String(type, StandardCharsets.US_ASCII);
                CRC32 crc = new CRC32(); crc.update(type);
                if (!header) {
                    if (!"IHDR".equals(name) || size != 13) throw new IOException("Missing PNG header");
                    byte[] data = new byte[13]; input.readFully(data); crc.update(data);
                    int width = integer(data, 0), height = integer(data, 4);
                    if (!SuperCaptureStatus.supportedSize(width, height)) throw new IOException("PNG dimensions too large");
                    header = true;
                } else {
                    if ("IHDR".equals(name)) throw new IOException("Duplicate PNG header");
                    int left = size;
                    while (left != 0) { int n = Math.min(left, scratch.length); input.readFully(scratch, 0, n); crc.update(scratch, 0, n); left -= n; }
                }
                if (crc.getValue() != Integer.toUnsignedLong(input.readInt())) throw new IOException("PNG checksum mismatch");
                remaining -= (long) size + 12;
                pixels |= "IDAT".equals(name);
                if ("IEND".equals(name)) {
                    if (size != 0 || !pixels || remaining != 0) throw new IOException("Invalid PNG end");
                    end = true; break;
                }
            }
            if (!header || !pixels || !end || remaining != 0) throw new IOException("Incomplete PNG");
        } catch (EOFException error) { throw new IOException("Truncated PNG", error); }
    }

    private static int integer(byte[] bytes, int offset) {
        return ((bytes[offset] & 255) << 24) | ((bytes[offset + 1] & 255) << 16)
                | ((bytes[offset + 2] & 255) << 8) | (bytes[offset + 3] & 255);
    }
}
