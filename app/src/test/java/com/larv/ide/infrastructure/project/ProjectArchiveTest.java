package com.larv.ide.infrastructure.project;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class ProjectArchiveTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static void write(File file, String text) throws IOException {
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    public void zipThenUnzipRestoresTheTree() throws Exception {
        File source = temp.newFolder("demo");
        write(new File(source, "Main.java"), "class Main {}");
        write(new File(source, "src/util/Helper.java"), "class Helper {}");
        write(new File(source, "README.md"), "hello");

        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        assertEquals(3, ProjectArchive.zip(source, archive));

        File restored = temp.newFolder("restored");
        assertEquals(3, ProjectArchive.unzip(
            new ByteArrayInputStream(archive.toByteArray()), restored));

        assertEquals("class Main {}",
            new String(Files.readAllBytes(new File(restored, "Main.java").toPath()),
                StandardCharsets.UTF_8));
        assertEquals("class Helper {}",
            new String(Files.readAllBytes(
                new File(restored, "src/util/Helper.java").toPath()),
                StandardCharsets.UTF_8));
        assertEquals("hello",
            new String(Files.readAllBytes(new File(restored, "README.md").toPath()),
                StandardCharsets.UTF_8));
    }

    @Test
    public void zipRejectsNonDirectories() throws Exception {
        File file = temp.newFile("plain.txt");
        try {
            ProjectArchive.zip(file, new ByteArrayOutputStream());
            assertTrue("expected an IOException", false);
        } catch (IOException expected) {
            // ok
        }
    }

    @Test
    public void unzipRejectsEntriesEscapingTheTarget() throws Exception {
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(archive)) {
            zip.putNextEntry(new ZipEntry("../escaped.txt"));
            zip.write("bad".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        File target = temp.newFolder("safe");
        try {
            ProjectArchive.unzip(new ByteArrayInputStream(archive.toByteArray()), target);
            assertTrue("expected an IOException", false);
        } catch (IOException expected) {
            assertFalse(new File(target.getParentFile(), "escaped.txt").exists());
        }
    }

    @Test
    public void uniqueDirectoryNeverOverwrites() throws Exception {
        File parent = temp.newFolder("projects");
        File first = ProjectArchive.uniqueDirectory(parent, "app");
        assertTrue(first.mkdirs());
        File second = ProjectArchive.uniqueDirectory(parent, "app");
        assertEquals("app-2", second.getName());
        File third = ProjectArchive.uniqueDirectory(parent, "bad:name");
        assertEquals("bad_name", third.getName());
    }

    @Test
    public void suggestedFileNameUsesTheProjectName() throws Exception {
        File dir = temp.newFolder("MyProject");
        assertEquals("MyProject.zip", ProjectArchive.suggestedFileName(dir));
    }
}
