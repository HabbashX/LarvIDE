package com.larv.ide.infrastructure.buildtools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

public class BuildToolRunCommandTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static String shell(File root, String tool) {
        List<String> cmd = BuildToolRunCommand.forTool(root, tool);
        if (cmd == null || cmd.size() != 3) return null;
        assertEquals("bash", cmd.get(0));
        assertEquals("-c", cmd.get(1));
        return cmd.get(2);
    }

    @Test
    public void gradlePrefersTheWrapper() throws Exception {
        File root = temp.newFolder("gradle");
        assertEquals("gradle run", shell(root, "gradle"));
        assertTrue(root, new File(root, "gradlew").createNewFile());
        assertEquals("sh gradlew run", shell(root, "gradle"));
    }

    private static void assertTrue(File file, boolean created) {
        if (!created) throw new AssertionError("could not create " + file);
    }

    @Test
    public void mavenPrefersTheWrapper() throws Exception {
        File root = temp.newFolder("maven");
        assertEquals("mvn compile exec:java", shell(root, "maven"));
        assertTrue(new File(root, "mvnw"), new File(root, "mvnw").createNewFile());
        assertEquals("sh mvnw compile exec:java", shell(root, "maven"));
    }

    @Test
    public void makeUsesTheRunTargetWhenPresent() throws Exception {
        File root = temp.newFolder("make");
        assertEquals("make", shell(root, "make"));
        try (java.io.FileOutputStream out =
                 new java.io.FileOutputStream(new File(root, "Makefile"))) {
            out.write("run:\n\tcargo run\n\nall:\n\t@echo hi\n".getBytes("UTF-8"));
        }
        assertEquals("make run", shell(root, "make"));
    }

    @Test
    public void simpleToolsHaveAConventionalRunCommand() throws Exception {
        File root = temp.newFolder("tools");
        assertEquals("cargo run", shell(root, "cargo"));
        assertEquals("go run .", shell(root, "go"));
        assertEquals("npm start", shell(root, "npm"));
        assertEquals("uv run", shell(root, "uv"));
        assertEquals("cmake --build build", shell(root, "cmake"));
    }

    @Test
    public void unknownToolFallsBack() throws Exception {
        File root = temp.newFolder("unknown");
        assertNull(BuildToolRunCommand.forTool(root, "none"));
        assertNull(BuildToolRunCommand.forTool(root, "javac"));
        assertNull(BuildToolRunCommand.forTool(root, null));
        assertNull(BuildToolRunCommand.forTool(null, "cargo"));
    }
}
