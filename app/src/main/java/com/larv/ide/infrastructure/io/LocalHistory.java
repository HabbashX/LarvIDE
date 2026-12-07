package com.larv.ide.infrastructure.io;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Per-file local history: before a file is overwritten, its previous content is
 * kept as a timestamped snapshot. Users can browse and restore earlier versions
 * from File → Local History, independent of Git.
 *
 * <p>Storage lives in {@code files/local_history/<hash>/<timestamp>.snap}. At
 * most {@link #MAX_ENTRIES_PER_FILE} versions are kept per file and the whole
 * store is capped at {@link #MAX_TOTAL_BYTES}. Only text files up to
 * {@link #MAX_SNAPSHOT_BYTES} are recorded, so binaries never fill the disk.</p>
 */
public final class LocalHistory {

    public static final int MAX_ENTRIES_PER_FILE = 20;
    public static final long MAX_TOTAL_BYTES = 20L * 1024 * 1024;
    public static final long MAX_SNAPSHOT_BYTES = 512L * 1024;
    /** Rapid saves collapse into one snapshot per minute. */
    public static final long DEFAULT_MIN_GAP_MS = 60_000L;

    /** One stored version of a file. */
    public static final class Entry {
        public final File snapshot;
        public final long timestamp;
        public final long size;

        Entry(File snapshot, long timestamp, long size) {
            this.snapshot = snapshot;
            this.timestamp = timestamp;
            this.size = size;
        }
    }

    private static volatile LocalHistory instance;

    private final File root;
    private final long minGapMs;

    public LocalHistory(File root, long minGapMs) {
        this.root = root;
        this.minGapMs = Math.max(0, minGapMs);
    }

    public static void init(Context context) {
        if (instance == null) {
            instance = new LocalHistory(new File(context.getFilesDir(), "local_history"),
                DEFAULT_MIN_GAP_MS);
        }
    }

    public static LocalHistory get() {
        return instance;
    }

    /** Never throws: history must not break a save. */
    public static void recordQuietly(File file) {
        LocalHistory history = instance;
        if (history == null || file == null) return;
        try {
            history.record(file);
        } catch (Exception ignored) {
        }
    }

    /** Snapshot {@code file}'s current content, unless unchanged or too soon. */
    public synchronized void record(File file) throws IOException {
        if (file == null || !file.isFile()) return;
        long length = file.length();
        if (length <= 0 || length > MAX_SNAPSHOT_BYTES) return;
        byte[] bytes = readAll(file);
        if (looksBinary(bytes)) return;

        File dir = new File(root, hash(file.getAbsolutePath()));
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return;
        List<Entry> existing = entriesIn(dir);
        if (!existing.isEmpty()) {
            Entry newest = existing.get(0);
            if (System.currentTimeMillis() - newest.timestamp < minGapMs) return;
            if (newest.size == bytes.length && sameContent(newest.snapshot, bytes)) return;
        }
        File snapshot = new File(dir, System.currentTimeMillis() + ".snap");
        try (FileOutputStream out = new FileOutputStream(snapshot)) {
            out.write(bytes);
        }
        pruneDir(dir);
        pruneTotal();
    }

    /** Stored versions of {@code file}, newest first. */
    public List<Entry> entries(File file) {
        if (file == null) return Collections.emptyList();
        return entriesIn(new File(root, hash(file.getAbsolutePath())));
    }

    /** Snapshot content as text (snapshots are text-only by construction). */
    public String read(Entry entry) {
        if (entry == null || !entry.snapshot.isFile()) return "";
        try {
            return new String(readAll(entry.snapshot), "UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    /** Copies a snapshot back over the file. */
    public boolean restore(Entry entry, File target) {
        if (entry == null || target == null || !entry.snapshot.isFile()) return false;
        try {
            byte[] bytes = readAll(entry.snapshot);
            try (FileOutputStream out = new FileOutputStream(target)) {
                out.write(bytes);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ internals

    private List<Entry> entriesIn(File dir) {
        List<Entry> out = new ArrayList<>();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".snap"));
        if (files == null) return out;
        for (File snapshot : files) {
            String name = snapshot.getName();
            try {
                long timestamp = Long.parseLong(
                    name.substring(0, name.length() - ".snap".length()));
                out.add(new Entry(snapshot, timestamp, snapshot.length()));
            } catch (NumberFormatException ignored) {
            }
        }
        out.sort((a, b) -> Long.compare(b.timestamp, a.timestamp));
        return out;
    }

    private void pruneDir(File dir) {
        List<Entry> entries = entriesIn(dir);
        for (int i = MAX_ENTRIES_PER_FILE; i < entries.size(); i++) {
            //noinspection ResultOfMethodCallIgnored
            entries.get(i).snapshot.delete();
        }
    }

    private void pruneTotal() {
        List<Entry> all = new ArrayList<>();
        File[] dirs = root.listFiles();
        if (dirs == null) return;
        for (File dir : dirs) {
            if (dir.isDirectory()) all.addAll(entriesIn(dir));
        }
        long total = 0;
        for (Entry entry : all) total += entry.size;
        if (total <= MAX_TOTAL_BYTES) return;
        all.sort((a, b) -> Long.compare(a.timestamp, b.timestamp)); // oldest first
        for (Entry entry : all) {
            if (total <= MAX_TOTAL_BYTES) break;
            if (entry.snapshot.delete()) total -= entry.size;
        }
    }

    private static boolean sameContent(File file, byte[] expected) {
        try {
            byte[] actual = readAll(file);
            if (actual.length != expected.length) return false;
            for (int i = 0; i < actual.length; i++) {
                if (actual[i] != expected[i]) return false;
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean looksBinary(byte[] bytes) {
        int limit = Math.min(bytes.length, 8000);
        for (int i = 0; i < limit; i++) {
            if (bytes[i] == 0) return true;
        }
        return false;
    }

    private static byte[] readAll(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(
                (int) Math.min(file.length(), 64 * 1024));
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    private static String hash(String path) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] bytes = digest.digest(path.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format(Locale.ROOT, "%02x", bytes[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(path.hashCode());
        }
    }
}
