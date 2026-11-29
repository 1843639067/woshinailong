package com.whoiswei.bushinailong.capture;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class CaptureStoreTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    static byte[] png(int width, int height) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); DataOutputStream out = new DataOutputStream(bytes);
        out.writeLong(0x89504e470d0a1a0aL);
        ByteArrayOutputStream header = new ByteArrayOutputStream(); DataOutputStream data = new DataOutputStream(header);
        data.writeInt(width); data.writeInt(height); data.write(new byte[]{8,6,0,0,0}); chunk(out, "IHDR", header.toByteArray());
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflate = new DeflaterOutputStream(compressed)) { deflate.write(new byte[]{0,1,2,3,4}); }
        chunk(out, "IDAT", compressed.toByteArray()); chunk(out, "IEND", new byte[0]); return bytes.toByteArray();
    }
    private static void chunk(DataOutputStream out, String type, byte[] data) throws IOException {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII); CRC32 crc = new CRC32(); crc.update(name); crc.update(data);
        out.writeInt(data.length); out.write(name); out.write(data); out.writeInt((int) crc.getValue());
    }
    @Test public void pendingImagesAreNotReadableAndCommitSurvivesProcessRestart() throws Exception {
        File directory = temporary.newFolder(); CaptureStore store = new CaptureStore(directory);
        CaptureStore.Entry entry = store.begin("pkg.selected", 10042, 1000);
        assertThrows(IOException.class, () -> store.image(entry.token()));
        Files.write(store.pending(entry.token()).toPath(), png(1, 1));
        File image = store.commit(entry.token()); assertTrue(image.isFile());
        CaptureStore reopened = new CaptureStore(directory);
        assertEquals("pkg.selected", reopened.entry(entry.token()).pkg()); assertEquals(10042, reopened.entry(entry.token()).uid());
        assertArrayEquals(png(1, 1), Files.readAllBytes(reopened.image(entry.token()).toPath()));
        assertThrows(IOException.class, () -> reopened.pending(entry.token()));
        assertThrows(IOException.class, () -> reopened.commit(entry.token()));
    }
    @Test public void invalidImagesNeverBecomeReadableAndAbortRemovesOnlyTheirFiles() throws Exception {
        CaptureStore store = new CaptureStore(temporary.newFolder()); CaptureStore.Entry entry = store.begin("pkg.a", 10001, 0);
        Files.write(store.pending(entry.token()).toPath(), new byte[]{1,2,3});
        assertThrows(IOException.class, () -> store.commit(entry.token()));
        assertThrows(IOException.class, () -> store.image(entry.token()));
        CaptureStore.Entry other = store.begin("pkg.b", 10002, 0);
        store.abort(entry.token()); assertThrows(IOException.class, () -> store.entry(entry.token()));
        assertEquals("pkg.b", store.entry(other.token()).pkg());
    }
    @Test public void pathTraversalAndMalformedTokensCannotReadOrDeleteFiles() throws Exception {
        File directory = temporary.newFolder(); CaptureStore store = new CaptureStore(directory);
        File outside = temporary.newFile("outside.png"); Files.write(outside.toPath(), png(1, 1));
        for (String token : new String[]{"../outside", "", "/absolute", "a".repeat(32)+".png", "G".repeat(32)}) {
            assertThrows(IOException.class, () -> store.pending(token)); assertThrows(IOException.class, () -> store.abort(token));
        }
        assertTrue(outside.isFile());
    }
    @Test public void checksumsTruncationOversizedDimensionsAndTrailingBytesAreRejected() throws Exception {
        File file = temporary.newFile(); byte[] good = png(1, 1);
        Files.write(file.toPath(), good); CaptureStore.validatePng(file);
        byte[] changed = good.clone(); changed[20] ^= 1; Files.write(file.toPath(), changed);
        assertThrows(IOException.class, () -> CaptureStore.validatePng(file));
        Files.write(file.toPath(), java.util.Arrays.copyOf(good, good.length-1));
        assertThrows(IOException.class, () -> CaptureStore.validatePng(file));
        Files.write(file.toPath(), png(Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertThrows(IOException.class, () -> CaptureStore.validatePng(file));
        Files.write(file.toPath(), java.util.Arrays.copyOf(good, good.length+1));
        assertThrows(IOException.class, () -> CaptureStore.validatePng(file));
    }
    @Test public void declaredChunkLengthCannotAllocateUnboundedData() throws Exception {
        File file = temporary.newFile(); byte[] bytes = png(1,1); bytes[33]=0x7f; bytes[34]=(byte)0xff; bytes[35]=(byte)0xff; bytes[36]=(byte)0xff;
        Files.write(file.toPath(), bytes); assertThrows(IOException.class, () -> CaptureStore.validatePng(file));
        try (RandomAccessFile large = new RandomAccessFile(file, "rw")) { large.setLength(SuperCaptureStatus.MAX_BYTES+1); }
        assertThrows(IOException.class, () -> CaptureStore.validatePng(file));
    }
    @Test public void expirationRetainsTheActiveClipboardImageAndUnknownFiles() throws Exception {
        File directory = temporary.newFolder(); CaptureStore store = new CaptureStore(directory);
        CaptureStore.Entry active = store.begin("pkg.a", 10001, 0);
        Files.write(store.pending(active.token()).toPath(), png(1,1)); store.commit(active.token()); store.markCopied(active.token());
        CaptureStore.Entry old = store.begin("pkg.a", 10001, 1);
        Files.write(store.pending(old.token()).toPath(), png(1,1)); store.commit(old.token());
        File unrelated = new File(directory, "notes.txt"); Files.writeString(unrelated.toPath(), "retained");
        store.begin("pkg.a", 10001, 24L*60*60*1000+100);
        assertTrue(store.image(active.token()).isFile()); assertThrows(IOException.class, () -> store.entry(old.token()));
        assertEquals("retained", Files.readString(unrelated.toPath()));
    }
    @Test public void selectedRuleRevisionSurvivesPreparationAndProcessRestart() throws Exception {
        File directory = temporary.newFolder(); CaptureStore store = new CaptureStore(directory);
        CaptureStore.Entry entry = store.begin("pkg.a", 10001, 0, 7);
        Files.write(store.pending(entry.token()).toPath(), png(1,1)); store.commit(entry.token());
        assertEquals(7, new CaptureStore(directory).entry(entry.token()).revision());
    }
    @Test public void aLostPublicationReplyCannotDeleteThePotentialClipboardImage() throws Exception {
        File directory = temporary.newFolder(); CaptureStore store = new CaptureStore(directory);
        CaptureStore.Entry entry = store.begin("pkg.a", 10001, 0);
        Files.write(store.pending(entry.token()).toPath(), png(1,1)); store.commit(entry.token());
        store.reservePublication(entry.token());
        CaptureStore restarted = new CaptureStore(directory); restarted.abort(entry.token());
        assertArrayEquals(png(1,1), Files.readAllBytes(restarted.image(entry.token()).toPath()));
    }
    @Test public void aDefinitelyRejectedPublicationStillCleansUpStaging() throws Exception {
        CaptureStore store = new CaptureStore(temporary.newFolder());
        CaptureStore.Entry entry = store.begin("pkg.a", 10001, 0);
        Files.write(store.pending(entry.token()).toPath(), png(1,1)); store.commit(entry.token());
        store.reservePublication(entry.token()); store.rejectPublication(entry.token()); store.abort(entry.token());
        assertThrows(IOException.class, () -> store.entry(entry.token()));
    }
    @Test public void copiedImagesAreNotDeletedByALateAbort() throws Exception {
        CaptureStore store = new CaptureStore(temporary.newFolder());
        CaptureStore.Entry entry = store.begin("pkg.a", 10001, 0);
        Files.write(store.pending(entry.token()).toPath(), png(1,1)); store.commit(entry.token()); store.markCopied(entry.token());
        store.abort(entry.token()); assertTrue(store.image(entry.token()).isFile());
    }
    @Test public void unconfirmedImagesCanExpireWithoutBecomingPermanentlyPinned() throws Exception {
        CaptureStore store = new CaptureStore(temporary.newFolder());
        CaptureStore.Entry entry = store.begin("pkg.a", 10001, 0);
        Files.write(store.pending(entry.token()).toPath(), png(1,1)); store.commit(entry.token()); store.reservePublication(entry.token());
        assertThrows(IOException.class, () -> store.reservePublication(entry.token()));
        store.begin("pkg.a", 10001, 24L*60*60*1000+100);
        assertThrows(IOException.class, () -> store.entry(entry.token()));
    }
    @Test public void oldMetadataWithoutNewPublicationFieldsRemainsReadable() throws Exception {
        File directory = temporary.newFolder(); CaptureStore store = new CaptureStore(directory);
        CaptureStore.Entry entry = store.begin("pkg.a", 10001, 0);
        Files.write(store.pending(entry.token()).toPath(), png(1,1)); store.commit(entry.token());
        Files.writeString(new File(directory, entry.token()+".meta").toPath(), "pkg=pkg.a\nuid=10001\ncreated=0\nready=true\n");
        CaptureStore.Entry old = new CaptureStore(directory).entry(entry.token());
        assertEquals(0, old.revision()); assertFalse(old.attempted()); assertTrue(old.ready());
    }
}
