package com.larv.ide.infrastructure.io;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

public class LocalHistoryTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static void write(File file, String text) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void recordsVersionsNewestFirstAndRestores() throws Exception {
        File root = temp.newFolder("history");
        File file = temp.newFile("A.java");
        LocalHistory history = new LocalHistory(root, 0);

        write(file, "v1");
        history.record(file);
        Thread.sleep(5);
        write(file, "v2");
        history.record(file);

        List<LocalHistory.Entry> entries = history.entries(file);
        assertEquals(2, entries.size());
        assertEquals("v2", history.read(entries.get(0)));
        assertEquals("v1", history.read(entries.get(1)));

        write(file, "v3");
        assertTrue(history.restore(entries.get(1), file));
        assertEquals("v1", read(file));
    }

    @Test
    public void skipsIdenticalContent() throws Exception {
        File root = temp.newFolder("history");
        File file = temp.newFile("A.java");
        LocalHistory history = new LocalHistory(root, 0);

        write(file, "same");
        history.record(file);
        Thread.sleep(5);
        history.record(file);

        assertEquals(1, history.entries(file).size());
    }

    @Test
    public void keepsOnlyTheNewestEntries() throws Exception {
        File root = temp.newFolder("history");
        File file = temp.newFile("A.java");
        LocalHistory history = new LocalHistory(root, 0);

        for (int i = 0; i < LocalHistory.MAX_ENTRIES_PER_FILE + 6; i++) {
            write(file, "version " + i);
            history.record(file);
            Thread.sleep(3);
        }

        assertEquals(LocalHistory.MAX_ENTRIES_PER_FILE, history.entries(file).size());
    }

    @Test
    public void ignoresBinaryAndMissingFiles() throws Exception {
        File root = temp.newFolder("history");
        LocalHistory history = new LocalHistory(root, 0);

        File binary = temp.newFile("image.bin");
        try (FileOutputStream out = new FileOutputStream(binary)) {
            out.write(new byte[]{1, 2, 0, 4, 5});
        }
        history.record(binary);
        history.record(new File(temp.getRoot(), "missing.txt"));

        assertTrue(history.entries(binary).isEmpty());
    }
}
