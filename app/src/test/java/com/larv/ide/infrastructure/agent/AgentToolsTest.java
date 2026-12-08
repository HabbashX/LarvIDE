package com.larv.ide.infrastructure.agent;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AgentToolsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private AgentTools tools(File root, CommandRunner runner) throws Exception {
        File undo = new File(root, ".undo");
        return new AgentTools(root, undo, runner);
    }

    @Test
    public void writeThenReadRoundTrip() throws Exception {
        File root = tmp.newFolder("project");
        AgentTools tools = tools(root, null);

        String write = tools.execute(AgentTools.WRITE_FILE,
            "{\"path\":\"src/Main.java\",\"content\":\"class Main {}\"}");
        assertFalse(write.startsWith("Error:"));
        assertTrue(write.contains("\"created\":true"));

        String read = tools.execute(AgentTools.READ_FILE, "{\"path\":\"src/Main.java\"}");
        assertTrue(read.contains("class Main {}"));
    }

    @Test
    public void editFileReplacesExactlyOneSnippet() throws Exception {
        File root = tmp.newFolder("project");
        AgentTools tools = tools(root, null);
        tools.execute(AgentTools.WRITE_FILE,
            "{\"path\":\"A.java\",\"content\":\"int a = 1;\\nint b = 2;\\n\"}");

        String edit = tools.execute(AgentTools.EDIT_FILE,
            "{\"path\":\"A.java\",\"old_text\":\"int b = 2;\",\"new_text\":\"int b = 3;\"}");
        assertFalse(edit.startsWith("Error:"));
        assertTrue(edit.contains("\"replacements\":1"));
        String read = tools.execute(AgentTools.READ_FILE, "{\"path\":\"A.java\"}");
        assertTrue(read.contains("int b = 3;"));
        assertTrue(read.contains("int a = 1;"));
    }

    @Test
    public void editFileRefusesMissingOrAmbiguousSnippets() throws Exception {
        File root = tmp.newFolder("project");
        AgentTools tools = tools(root, null);
        tools.execute(AgentTools.WRITE_FILE,
            "{\"path\":\"A.java\",\"content\":\"x();\\nx();\\n\"}");

        String missing = tools.execute(AgentTools.EDIT_FILE,
            "{\"path\":\"A.java\",\"old_text\":\"nope\",\"new_text\":\"y\"}");
        assertTrue(missing.startsWith("Error:"));

        String ambiguous = tools.execute(AgentTools.EDIT_FILE,
            "{\"path\":\"A.java\",\"old_text\":\"x();\",\"new_text\":\"y();\"}");
        assertTrue(ambiguous.startsWith("Error:"));

        String all = tools.execute(AgentTools.EDIT_FILE,
            "{\"path\":\"A.java\",\"old_text\":\"x();\",\"new_text\":\"y();\","
                + "\"replace_all\":true}");
        assertFalse(all.startsWith("Error:"));
        String read = tools.execute(AgentTools.READ_FILE, "{\"path\":\"A.java\"}");
        assertFalse(read.contains("x();"));
    }

    @Test
    public void approvalCanDenyACommandOrAnEdit() throws Exception {
        File root = tmp.newFolder("project");
        AgentTools tools = tools(root, (command, timeout, output) ->
            new CommandRunner.Result(0, command, false, false, false));
        tools.setApproval((kind, title, detail) -> false);

        String command = tools.execute(AgentTools.RUN_COMMAND, "{\"command\":\"rm -rf build\"}");
        assertTrue(command.startsWith("Error:"));
        String write = tools.execute(AgentTools.WRITE_FILE,
            "{\"path\":\"B.java\",\"content\":\"class B {}\"}");
        assertTrue(write.startsWith("Error:"));
        assertFalse(new File(root, "B.java").exists());
    }

    @Test
    public void longToolOutputKeepsHeadAndTail() {
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 20_000; i++) huge.append("line ").append(i).append('\n');
        huge.append("THE ERROR AT THE END");
        String capped = AgentEngine.capToolResult(huge.toString());
        assertTrue(capped.length() < huge.length());
        assertTrue(capped.startsWith("line 0"));
        assertTrue(capped.endsWith("THE ERROR AT THE END"));
        assertTrue(capped.contains("characters omitted"));
        assertEquals("short", AgentEngine.capToolResult("short"));
    }

    @Test
    public void truncationFinishReasons() {
        assertTrue(AgentEngine.isTruncated("length"));
        assertTrue(AgentEngine.isTruncated("max_tokens"));
        assertFalse(AgentEngine.isTruncated("stop"));
        assertFalse(AgentEngine.isTruncated(null));
    }

    @Test
    public void configureProjectOnlyChangesKnownFields() throws Exception {
        File root = tmp.newFolder("project");
        Files.write(new File(root, "Main.java").toPath(),
            "class Main {}".getBytes(StandardCharsets.UTF_8));
        AgentTools tools = tools(root, null);

        String result = tools.execute(AgentTools.CONFIGURE_PROJECT,
            "{\"author\":\"Larv\",\"max_servers\":2,\"run_args\":[\"-Xmx256m\"]}");
        assertFalse(result, result.startsWith("Error:"));

        com.larv.ide.infrastructure.projectconfig.ProjectConfig config =
            com.larv.ide.infrastructure.projectconfig.ProjectConfigStore.load(root);
        assertEquals("Larv", config.author);
        assertEquals(2, config.lsp.maxServers);
        assertEquals("-Xmx256m", config.run.args.get(0));
        // Untouched fields keep their defaults.
        assertEquals("java", config.language);
    }

    @Test
    public void configureProjectRejectsInvalidValues() throws Exception {
        File root = tmp.newFolder("project");
        AgentTools tools = tools(root, null);

        assertTrue(tools.execute(AgentTools.CONFIGURE_PROJECT,
            "{\"lsp_servers\":[\"definitely-not-a-server\"]}").startsWith("Error:"));
        assertTrue(tools.execute(AgentTools.CONFIGURE_PROJECT,
            "{\"max_servers\":9}").startsWith("Error:"));
        assertTrue(tools.execute(AgentTools.CONFIGURE_PROJECT,
            "{\"language\":\"klingon\"}").startsWith("Error:"));
    }

    @Test
    public void fileToolsCannotTouchTheManagedConfig() throws Exception {
        File root = tmp.newFolder("project");
        Files.write(new File(root, "Main.java").toPath(),
            "class Main {}".getBytes(StandardCharsets.UTF_8));
        AgentTools tools = tools(root, null);
        // Create the config through the allowed tool first.
        assertFalse(tools.execute(AgentTools.CONFIGURE_PROJECT, "{}").startsWith("Error:"));

        String write = tools.execute(AgentTools.WRITE_FILE,
            "{\"path\":\"larv_config/config.larvey\",\"content\":\"project { }\"}");
        assertTrue(write.startsWith("Error:"));
        String edit = tools.execute(AgentTools.EDIT_FILE,
            "{\"path\":\"larv_config/config.larvey\",\"old_text\":\"a\",\"new_text\":\"b\"}");
        assertTrue(edit.startsWith("Error:"));
        // Reading is still allowed.
        String read = tools.execute(AgentTools.READ_FILE,
            "{\"path\":\"larv_config/config.larvey\"}");
        assertFalse(read.startsWith("Error:"));
    }

    @Test
    public void rejectsPathsOutsideTheProject() throws Exception {
        File root = tmp.newFolder("project");
        AgentTools tools = tools(root, null);

        String read = tools.execute(AgentTools.READ_FILE, "{\"path\":\"../secret.txt\"}");
        assertTrue(read.startsWith("Error:"));

        String write = tools.execute(AgentTools.WRITE_FILE,
            "{\"path\":\"../escaped.txt\",\"content\":\"x\"}");
        assertTrue(write.startsWith("Error:"));
        assertFalse(new File(tmp.getRoot(), "escaped.txt").exists());
    }

    @Test
    public void absolutePathInsideProjectIsReRooted() throws Exception {
        File root = tmp.newFolder("project");
        Files.write(new File(root, "Main.java").toPath(),
            "class Main {}".getBytes(StandardCharsets.UTF_8));
        AgentTools tools = tools(root, null);

        String read = tools.execute(AgentTools.READ_FILE,
            "{\"path\":\"" + new File(root, "Main.java").getAbsolutePath()
                .replace("\\", "\\\\") + "\"}");
        assertTrue(read.contains("class Main {}"));
    }

    @Test
    public void listSkipsIgnoredFoldersAndSearchFindsMatches() throws Exception {
        File root = tmp.newFolder("project");
        File src = new File(root, "src");
        src.mkdirs();
        Files.write(new File(src, "A.java").toPath(),
            "class A { int needle = 1; }".getBytes(StandardCharsets.UTF_8));
        File git = new File(root, ".git");
        git.mkdirs();
        Files.write(new File(git, "hidden.txt").toPath(),
            "needle".getBytes(StandardCharsets.UTF_8));
        AgentTools tools = tools(root, null);

        String list = tools.execute(AgentTools.LIST_FILES, "{\"depth\":3}");
        assertTrue(list.contains("src/"));
        assertTrue(list.contains("A.java"));
        assertFalse(list.contains(".git"));

        String search = tools.execute(AgentTools.SEARCH_TEXT, "{\"query\":\"needle\"}");
        assertTrue(search.contains("src/A.java:1"));
        assertFalse(search.contains(".git"));

        String glob = tools.execute(AgentTools.SEARCH_TEXT,
            "{\"query\":\"needle\",\"glob\":\"*.kt\"}");
        assertTrue(glob.startsWith("No matches"));
    }

    @Test
    public void writeSnapshotCanBeUndone() throws Exception {
        File root = tmp.newFolder("project");
        File target = new File(root, "A.java");
        Files.write(target.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        AgentTools tools = tools(root, null);

        String result = tools.execute(AgentTools.WRITE_FILE,
            "{\"path\":\"A.java\",\"content\":\"new\"}");
        JsonObject json = JsonParser.parseString(result).getAsJsonObject();
        assertTrue(json.has("undoId"));
        File undoFile = new File(new File(root, ".undo"), json.get("undoId").getAsString());

        String message = AgentTools.undo(root, undoFile, "A.java", false);
        assertTrue(message.startsWith("Restored"));
        assertEquals("old", new String(Files.readAllBytes(target.toPath()),
            StandardCharsets.UTF_8));
    }

    @Test
    public void createdFileUndoDeletesIt() throws Exception {
        File root = tmp.newFolder("project");
        AgentTools tools = tools(root, null);
        tools.execute(AgentTools.WRITE_FILE,
            "{\"path\":\"New.java\",\"content\":\"x\"}");
        File target = new File(root, "New.java");
        assertTrue(target.exists());

        AgentTools.undo(root, null, "New.java", true);
        assertFalse(target.exists());
    }

    @Test
    public void runCommandWithoutRunnerIsAnError() throws Exception {
        File root = tmp.newFolder("project");
        AgentTools tools = tools(root, null);
        String result = tools.execute(AgentTools.RUN_COMMAND, "{\"command\":\"ls\"}");
        assertTrue(result.startsWith("Error:"));
    }

    @Test
    public void runCommandFormatsOutputAndForwardsLiveLines() throws Exception {
        File root = tmp.newFolder("project");
        StringBuilder live = new StringBuilder();
        CommandRunner fake = (command, timeout, output) -> {
            if (output != null) output.accept("live line\n");
            return new CommandRunner.Result(0, "hello\nworld", false, false);
        };
        AgentTools tools = tools(root, fake);
        String result = tools.execute(AgentTools.RUN_COMMAND,
            "{\"command\":\"echo hi\",\"timeout_seconds\":10}",
            chunk -> live.append(chunk));

        assertTrue(result.contains("$ echo hi"));
        assertTrue(result.contains("hello"));
        assertTrue(result.contains("[exit code: 0]"));
        assertEquals("live line\n", live.toString());
    }

    @Test
    public void runCommandReportsTimeout() throws Exception {
        File root = tmp.newFolder("project");
        CommandRunner fake = (command, timeout, output) ->
            new CommandRunner.Result(-1, "partial", true, true);
        AgentTools tools = tools(root, fake);
        String result = tools.execute(AgentTools.RUN_COMMAND,
            "{\"command\":\"sleep 1000\",\"timeout_seconds\":5}");
        assertTrue(result.contains("[timed out after 5s; process killed]"));
        assertTrue(result.contains("[output truncated]"));
    }

    @Test
    public void specsExposeAllTools() {
        boolean run = false;
        for (AgentTools.ToolSpec spec : AgentTools.specs()) {
            if (AgentTools.RUN_COMMAND.equals(spec.name)) run = true;
        }
        assertTrue("run_command must be advertised to the model", run);
    }
}
