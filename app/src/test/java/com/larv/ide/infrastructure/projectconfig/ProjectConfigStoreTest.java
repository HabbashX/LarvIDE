package com.larv.ide.infrastructure.projectconfig;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class ProjectConfigStoreTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Before
    public void clearCache() {
        ProjectConfigStore.setErrorReporter(null);
    }

    private static void write(File file, String text) throws Exception {
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static final String SAMPLE = ""
        + "project {\n"
        + "  name = \"GazaPay\"\n"
        + "  author = \"Habbash\"\n"
        + "  language = \"java\"\n"
        + "  build {\n"
        + "    tool = \"gradle\"\n"
        + "    entry = \"src/Main.java\"\n"
        + "  }\n"
        + "  lsp {\n"
        + "    servers = [\"java\"]\n"
        + "    maxServers = 1\n"
        + "    defaultMaxServers = 1\n"
        + "  }\n"
        + "  run {\n"
        + "    args = [\"--enable-preview\"]\n"
        + "    packages = [\"openjdk-17\"]\n"
        + "  }\n"
        + "}\n";

    @Test
    public void mapsEveryFieldFromLarvey() throws Exception {
        File root = temp.newFolder("app");
        write(ProjectConfigStore.configFile(root), SAMPLE);
        ProjectConfigStore.invalidate(root);

        ProjectConfig config = ProjectConfigStore.load(root);
        assertEquals("GazaPay", config.name);
        assertEquals("Habbash", config.author);
        assertEquals("java", config.language);
        assertEquals("gradle", config.build.tool);
        assertEquals("src/Main.java", config.build.entry);
        assertTrue(config.allowsServer("java"));
        assertEquals(1, config.effectiveMaxServers());
        assertEquals("--enable-preview", config.run.args.get(0));
        assertEquals("openjdk-17", config.run.packages.get(0));
    }

    @Test
    public void serializesAndReadsBack() throws Exception {
        File root = temp.newFolder("app");
        ProjectConfig config = new ProjectConfig();
        config.name = "Demo";
        config.author = "Dev";
        config.language = "python";
        config.lsp.servers.add("python");
        config.lsp.maxServers = 2;
        config.run.args.add("input.txt");
        config.run.packages.add("python-pip");

        assertTrue(ProjectConfigStore.save(root, config));
        ProjectConfigStore.invalidate(root);
        ProjectConfig loaded = ProjectConfigStore.load(root);

        assertEquals("Demo", loaded.name);
        assertEquals("Dev", loaded.author);
        assertEquals("python", loaded.language);
        assertTrue(loaded.allowsServer("python"));
        assertEquals(2, loaded.lsp.maxServers);
        assertEquals("input.txt", loaded.run.args.get(0));
        assertEquals("python-pip", loaded.run.packages.get(0));
    }

    @Test
    public void missingFileIsRecreatedFromDefaults() throws Exception {
        File root = temp.newFolder("hello");
        write(new File(root, "Main.java"), "class Main {}");
        ProjectConfigStore.invalidate(root);

        ProjectConfig config = ProjectConfigStore.load(root);
        assertEquals("java", config.language);
        assertTrue(config.allowsServer("java"));
        assertTrue(ProjectConfigStore.configFile(root).isFile());
    }

    @Test
    public void brokenFileIsKeptAndDefaultsAreUsed() throws Exception {
        File root = temp.newFolder("broken");
        File file = ProjectConfigStore.configFile(root);
        write(file, "project { name = ");
        ProjectConfigStore.invalidate(root);

        final String[] reported = {null};
        ProjectConfigStore.setErrorReporter((dir, message) -> reported[0] = message);
        ProjectConfig config = ProjectConfigStore.load(root);

        assertNotNull(config);
        assertNotNull(reported[0]);
        assertEquals("project { name = ",
            new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void unsafeFunctionsAreRejectedWithoutTouchingTheFile() throws Exception {
        File root = temp.newFolder("unsafe");
        File file = ProjectConfigStore.configFile(root);
        String source = "project { name = file(\"/etc/hosts\") }";
        write(file, source);
        ProjectConfigStore.invalidate(root);

        ProjectConfig config = ProjectConfigStore.load(root);
        assertNotNull(config);
        assertEquals(source, new String(Files.readAllBytes(file.toPath()),
            StandardCharsets.UTF_8));
    }

    @Test
    public void protectedPathsCoverTheWholeFolder() throws Exception {
        File root = temp.newFolder("guarded");
        File config = ProjectConfigStore.configFile(root);
        assertTrue(ProjectConfigStore.isConfigFile(config));
        assertTrue(ProjectConfigStore.isProtectedPath(root, config));
        assertTrue(ProjectConfigStore.isProtectedPath(root,
            new File(config.getParentFile(), "other.larvey")));
        assertFalse(ProjectConfigStore.isProtectedPath(root, new File(root, "Main.java")));
        assertFalse(ProjectConfigStore.isConfigFile(new File(root, "config.larvey")));
    }
}
