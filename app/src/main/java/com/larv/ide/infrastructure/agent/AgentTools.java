package com.larv.ide.infrastructure.agent;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The tools the agent can call to inspect and modify the user's project.
 *
 * <p>Every path is resolved against the project root and rejected if it
 * escapes it (absolute paths are re-rooted, {@code ..} is refused). Reads are
 * capped so one huge file cannot blow up the context.
 */
public final class AgentTools {

    public static final String LIST_FILES = "list_files";
    public static final String READ_FILE = "read_file";
    public static final String WRITE_FILE = "write_file";
    public static final String EDIT_FILE = "edit_file";
    public static final String SEARCH_TEXT = "search_text";
    public static final String RUN_COMMAND = "run_command";
    public static final String CONFIGURE_PROJECT = "configure_project";

    private static final int MAX_LIST = 300;
    private static final int MAX_READ_LINES = 1500;
    private static final long MAX_READ_BYTES = 140_000;
    private static final int MAX_WRITE_CHARS = 600_000;
    private static final long MAX_EDIT_BYTES = 1_500_000;
    private static final int MAX_MATCHES = 60;
    private static final long MAX_SEARCH_FILE = 512 * 1024;

    private static final Set<String> IGNORED_DIRS = new HashSet<>(Arrays.asList(
        ".git", ".gradle", ".idea", ".cxx", ".larv", "build", "node_modules",
        "__pycache__", ".dart_tool", ".next", "target", "dist", ".vs"));

    /** Asks the user before a sensitive action. Called on a worker thread. */
    public interface Approval {
        String KIND_COMMAND = "command";
        String KIND_EDIT = "edit";

        /** Blocks until the user decides; true allows the action. */
        boolean request(String kind, String title, String detail);
    }

    private final File projectRoot;
    private final File undoDir;
    private final CommandRunner commandRunner;
    private Approval approval;

    public void setApproval(Approval approval) {
        this.approval = approval;
    }

    public AgentTools(File projectRoot, File undoDir) {
        this(projectRoot, undoDir, null);
    }

    public AgentTools(File projectRoot, File undoDir, CommandRunner commandRunner) {
        this.projectRoot = projectRoot;
        this.undoDir = undoDir;
        this.commandRunner = commandRunner;
    }

    public static boolean isIgnoredDirectory(String name) {
        return name != null && IGNORED_DIRS.contains(name);
    }

    /* --------------------------------------------------------------------- */
    /* Tool specs                                                            */
    /* --------------------------------------------------------------------- */

    public static final class ToolSpec {
        public final String name;
        public final String description;
        public final Map<String, Object> parameters;

        ToolSpec(String name, String description, Map<String, Object> parameters) {
            this.name = name;
            this.description = description;
            this.parameters = parameters;
        }
    }

    public static List<ToolSpec> specs() {
        List<ToolSpec> specs = new ArrayList<>();

        Map<String, Object> listProps = new LinkedHashMap<>();
        listProps.put("path", stringProp("Folder relative to the project root. Omit for the root."));
        listProps.put("depth", intProp("How many folder levels to show (1-5, default 2)."));
        specs.add(new ToolSpec(LIST_FILES,
            "List files and folders inside the project. Paths are relative to the project root. "
                + "Use depth 1 for the top level, 2-4 to explore a package.",
            schema(listProps)));

        Map<String, Object> readProps = new LinkedHashMap<>();
        readProps.put("path", stringProp("File path relative to the project root."));
        readProps.put("start_line", intProp("First line to return (1-based, optional)."));
        readProps.put("end_line", intProp("Last line to return (optional)."));
        specs.add(new ToolSpec(READ_FILE,
            "Read a UTF-8 text file from the project with line numbers. "
                + "Use start_line/end_line for very large files.",
            schema(readProps, "path")));

        Map<String, Object> writeProps = new LinkedHashMap<>();
        writeProps.put("path", stringProp("File path relative to the project root."));
        writeProps.put("content", stringProp(
            "The COMPLETE new file content (not a diff). Empty string creates an empty file."));
        specs.add(new ToolSpec(WRITE_FILE,
            "Create or overwrite a file in the project. Always pass the COMPLETE new file content, "
                + "not a diff or a fragment. Parent folders are created automatically. "
                + "Read the file first if you need to preserve code you are not changing.",
            schema(writeProps, "path", "content")));

        Map<String, Object> editProps = new LinkedHashMap<>();
        editProps.put("path", stringProp("File path relative to the project root."));
        editProps.put("old_text", stringProp(
            "The exact existing text to replace, copied from the file. Include enough "
                + "surrounding lines to be unique."));
        editProps.put("new_text", stringProp(
            "The replacement text. An empty string deletes the snippet."));
        editProps.put("replace_all", boolProp(
            "Replace every occurrence (default false, when old_text must be unique)."));
        specs.add(new ToolSpec(EDIT_FILE,
            "Edit an existing file by replacing an exact snippet instead of rewriting the "
                + "whole file. Far cheaper and safer than write_file for small changes: read "
                + "the file first, then pass the exact text to replace. The edit fails if "
                + "old_text is missing or ambiguous.",
            schema(editProps, "path", "old_text", "new_text")));

        Map<String, Object> searchProps = new LinkedHashMap<>();
        searchProps.put("query", stringProp("Literal text to look for (case-insensitive)."));
        searchProps.put("glob", stringProp("Only search files whose name matches, e.g. *.java."));
        specs.add(new ToolSpec(SEARCH_TEXT,
            "Search the project's text files for a literal string and return matching path:line. "
                + "Optionally restrict to files matching a glob like *.java.",
            schema(searchProps, "query")));

        Map<String, Object> runProps = new LinkedHashMap<>();
        runProps.put("command", stringProp(
            "Shell command, run with the project root as working directory, e.g. "
                + "\"node index.js\" or \"javac Main.java && java Main\"."));
        runProps.put("timeout_seconds", intProp(
            "Kill the command after this many seconds (5-300, default 120)."));
        specs.add(new ToolSpec(RUN_COMMAND,
            "Run a shell command inside the project's embedded Linux environment "
                + "(Termux prefix through proot). Use it to build, test or run the application. "
                + "stdout and stderr are captured and returned with the exit code. "
                + "Commands are NON-interactive: stdin is closed, so never start a program "
                + "that waits for input. Prefer the project's build tool when one exists.",
            schema(runProps, "command")));

        // Constrained project configuration: only these fields, never new ones.
        Map<String, Object> configProps = new LinkedHashMap<>();
        configProps.put("name", stringProp("Project name."));
        configProps.put("author", stringProp("Author name."));
        configProps.put("language", stringProp(
            "Language id, e.g. java, python, cpp, javascript, html, css, sql, go, rust."));
        configProps.put("build_tool", stringProp(
            "Build tool: none, gradle, maven, make, cmake, npm or cargo."));
        configProps.put("entry", stringProp("Entry file relative to the project root."));
        configProps.put("lsp_servers", arrayProp(
            "Language server ids allowed to run for this project (from the app's known "
                + "servers). Replaces the current list.",
            "string"));
        configProps.put("max_servers", intProp(
            "Maximum concurrently running language servers (1-4)."));
        configProps.put("run_args", arrayProp(
            "Arguments passed when running the project. Replaces the current list.",
            "string"));
        configProps.put("packages", arrayProp(
            "Termux packages the project expects. Replaces the current list.",
            "string"));
        specs.add(new ToolSpec(CONFIGURE_PROJECT,
            "Change values in the project's larv_config/config.larvey. This is the ONLY "
                + "way to modify that file: it cannot add fields or blocks, only set the "
                + "listed values. Omit a field to keep it unchanged. Arrays replace the "
                + "whole list.",
            schema(configProps)));

        return specs;
    }

    private static Map<String, Object> arrayProp(String description, String itemType) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "array");
        m.put("description", description);
        Map<String, Object> items = new LinkedHashMap<>();
        items.put("type", itemType);
        m.put("items", items);
        return m;
    }

    private static Map<String, Object> schema(Map<String, Object> properties,
                                              String... required) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", "object");
        s.put("properties", properties);
        if (required.length > 0) s.put("required", Arrays.asList(required));
        return s;
    }

    private static Map<String, Object> stringProp(String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "string");
        m.put("description", description);
        return m;
    }

    private static Map<String, Object> intProp(String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "integer");
        m.put("description", description);
        return m;
    }

    private static Map<String, Object> boolProp(String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "boolean");
        m.put("description", description);
        return m;
    }

    /* --------------------------------------------------------------------- */
    /* Execution                                                             */
    /* --------------------------------------------------------------------- */

    /** Runs one tool call. Errors come back as text starting with "Error:". */
    public String execute(String name, String argsJson) {
        return execute(name, argsJson, null);
    }

    /**
     * Runs one tool call, forwarding live command output to {@code output}
     * (used by run_command so the UI can show the terminal output as it grows).
     */
    public String execute(String name, String argsJson, java.util.function.Consumer<String> output) {
        try {
            JsonObject args = parseArgs(argsJson);
            if (LIST_FILES.equals(name)) return listFiles(args);
            if (READ_FILE.equals(name)) return readFile(args);
            if (WRITE_FILE.equals(name)) return writeFile(args);
            if (EDIT_FILE.equals(name)) return editFile(args);
            if (SEARCH_TEXT.equals(name)) return searchText(args);
            if (RUN_COMMAND.equals(name)) return runCommand(args, output);
            if (CONFIGURE_PROJECT.equals(name)) return configureProject(args);
            return "Error: unknown tool '" + name + "'";
        } catch (Exception e) {
            String msg = e.getMessage();
            return "Error: " + (msg == null ? e.getClass().getSimpleName() : msg);
        }
    }

    private static JsonObject parseArgs(String argsJson) {
        if (argsJson == null || argsJson.trim().isEmpty()) return new JsonObject();
        try {
            return JsonParser.parseString(argsJson).getAsJsonObject();
        } catch (Exception e) {
            throw new IllegalArgumentException("invalid tool arguments (must be a JSON object)");
        }
    }

    private String listFiles(JsonObject args) throws Exception {
        File dir = resolve(optString(args, "path", ""));
        if (!dir.isDirectory()) return "Error: not a directory: " + relPath(dir);
        int depth = 2;
        if (args.has("depth") && !args.get("depth").isJsonNull()) {
            depth = Math.max(1, Math.min(5, args.get("depth").getAsInt()));
        }
        StringBuilder sb = new StringBuilder();
        sb.append(relPath(dir)).append("/\n");
        int[] count = {0};
        boolean truncated = walk(dir, 0, depth, sb, count);
        if (truncated) {
            sb.append("… (truncated at ").append(MAX_LIST).append(" entries)\n");
        }
        return sb.toString();
    }

    private boolean walk(File dir, int level, int maxDepth, StringBuilder sb, int[] count) {
        File[] children = dir.listFiles();
        if (children == null) return false;
        Arrays.sort(children, Comparator.comparing(File::getName,
            String.CASE_INSENSITIVE_ORDER));
        // String.repeat() is Android 11+, so build the indent manually.
        String indent = spaces((level + 1) * 2);
        for (File c : children) {
            if (count[0] >= MAX_LIST) return true;
            if (c.isDirectory() && IGNORED_DIRS.contains(c.getName())) continue;
            if (c.isDirectory()) {
                sb.append(indent).append(c.getName()).append("/\n");
                count[0]++;
                if (level + 1 < maxDepth && walk(c, level + 1, maxDepth, sb, count)) {
                    return true;
                }
            } else {
                sb.append(indent).append(c.getName());
                long len = c.length();
                if (len >= 1024) sb.append(" (").append(len / 1024).append(" KB)");
                sb.append("\n");
                count[0]++;
            }
        }
        return false;
    }

    private String readFile(JsonObject args) throws Exception {
        String path = requireString(args, "path");
        File f = resolve(path);
        if (!f.isFile()) return "Error: not a file: " + relPath(f);
        int start = args.has("start_line") && !args.get("start_line").isJsonNull()
            ? Math.max(1, args.get("start_line").getAsInt()) : 1;
        int end = args.has("end_line") && !args.get("end_line").isJsonNull()
            ? args.get("end_line").getAsInt() : Integer.MAX_VALUE;
        StringBuilder out = new StringBuilder();
        long bytes = 0;
        int lineNo = 0;
        int returned = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                lineNo++;
                if (lineNo < start) continue;
                if (lineNo > end) break;
                if (returned >= MAX_READ_LINES || bytes > MAX_READ_BYTES) {
                    out.append("… (truncated at line ").append(lineNo - 1)
                        .append("; read the rest with start_line)\n");
                    break;
                }
                out.append(String.format(Locale.US, "%4d| %s\n", lineNo, line));
                bytes += line.length() + 8;
                returned++;
            }
        }
        if (out.length() == 0) return "(empty or past end of file: " + relPath(f) + ")";
        return out.toString();
    }

    private String writeFile(JsonObject args) throws Exception {
        String path = requireString(args, "path");
        String content = args.has("content") && !args.get("content").isJsonNull()
            ? args.get("content").getAsString() : "";
        if (content.length() > MAX_WRITE_CHARS) {
            return "Error: content is too large (" + content.length() + " chars, max "
                + MAX_WRITE_CHARS + "). Split the change into smaller files or edits.";
        }
        File f = resolve(path);
        if (f.isDirectory()) return "Error: is a directory: " + relPath(f);
        if (isManagedConfig(f)) return managedConfigError();
        File parent = f.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return "Error: cannot create folder " + relPath(parent);
        }
        boolean existed = f.isFile();
        if (!requestEditApproval(f, existed ? readText(f) : "", content)) {
            return "Error: the user rejected this change.";
        }
        String undoId = snapshotForUndo(f);
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
        }
        AgentFileChanges.report(f.getAbsolutePath());
        JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        r.addProperty("path", relPath(f));
        r.addProperty("created", !existed);
        r.addProperty("bytes", data.length);
        if (undoId != null) r.addProperty("undoId", undoId);
        return r.toString();
    }

    private boolean isManagedConfig(File file) {
        return com.larv.ide.infrastructure.projectconfig.ProjectConfigStore
            .isProtectedPath(projectRoot, file);
    }

    private static String managedConfigError() {
        return "Error: larv_config is managed by the configuration editor. "
            + "Use configure_project to change project settings.";
    }

    /**
     * Changes existing values in larv_config/config.larvey. The argument set is
     * fixed by the tool schema, so the agent cannot introduce new fields.
     */
    private String configureProject(JsonObject args) throws Exception {
        com.larv.ide.infrastructure.projectconfig.ProjectConfig config =
            com.larv.ide.infrastructure.projectconfig.ProjectConfigStore.load(projectRoot);

        if (args.has("name") && !args.get("name").isJsonNull()) {
            config.name = args.get("name").getAsString().trim();
        }
        if (args.has("author") && !args.get("author").isJsonNull()) {
            config.author = args.get("author").getAsString().trim();
        }
        if (args.has("language") && !args.get("language").isJsonNull()) {
            String language = args.get("language").getAsString().trim()
                .toLowerCase(Locale.ROOT);
            if (!com.larv.ide.infrastructure.projectconfig.ProjectConfig.KNOWN_LANGUAGES
                .contains(language)) {
                return "Error: unknown language '" + language + "'";
            }
            config.language = language;
        }
        if (args.has("build_tool") && !args.get("build_tool").isJsonNull()) {
            String tool = args.get("build_tool").getAsString().trim()
                .toLowerCase(Locale.ROOT);
            if (!com.larv.ide.infrastructure.projectconfig.ProjectConfig.KNOWN_BUILD_TOOLS
                .contains(tool)) {
                return "Error: unknown build tool '" + tool + "'";
            }
            config.build.tool = tool;
        }
        if (args.has("entry") && !args.get("entry").isJsonNull()) {
            config.build.entry = args.get("entry").getAsString().trim();
        }
        if (args.has("lsp_servers") && args.get("lsp_servers").isJsonArray()) {
            List<String> servers = new ArrayList<>();
            for (com.google.gson.JsonElement element : args.getAsJsonArray("lsp_servers")) {
                if (element == null || element.isJsonNull()) continue;
                String id = element.getAsString().trim();
                if (com.larv.ide.infrastructure.analysis.LspProvider.byId(id) == null) {
                    return "Error: unknown language server '" + id + "'";
                }
                if (!servers.contains(id)) servers.add(id);
            }
            config.lsp.servers = servers;
        }
        if (args.has("max_servers") && !args.get("max_servers").isJsonNull()) {
            int max = args.get("max_servers").getAsInt();
            if (max < 1 || max > 4) return "Error: max_servers must be between 1 and 4";
            config.lsp.maxServers = max;
        }
        if (args.has("run_args") && args.get("run_args").isJsonArray()) {
            config.run.args = stringList(args.getAsJsonArray("run_args"));
        }
        if (args.has("packages") && args.get("packages").isJsonArray()) {
            config.run.packages = stringList(args.getAsJsonArray("packages"));
        }

        if (!com.larv.ide.infrastructure.projectconfig.ProjectConfigStore
            .save(projectRoot, config)) {
            return "Error: could not save larv_config/config.larvey";
        }
        JsonObject result = new JsonObject();
        result.addProperty("ok", true);
        result.addProperty("path", "larv_config/config.larvey");
        result.addProperty("language", config.language);
        result.addProperty("maxServers", config.effectiveMaxServers());
        return result.toString();
    }

    private static List<String> stringList(com.google.gson.JsonArray array) {
        List<String> out = new ArrayList<>();
        if (array == null) return out;
        for (com.google.gson.JsonElement element : array) {
            if (element == null || element.isJsonNull()) continue;
            String value = element.getAsString().trim();
            if (!value.isEmpty()) out.add(value);
        }
        return out;
    }

    /** Copies a file into the undo folder; returns the undo id or null. */
    private String snapshotForUndo(File f) throws Exception {
        if (!f.isFile()) return null;
        if (!undoDir.exists()) undoDir.mkdirs();
        String undoId = System.currentTimeMillis() + "_" + sanitize(f.getName());
        copy(f, new File(undoDir, undoId));
        return undoId;
    }

    /**
     * Surgical edit: replaces one exact snippet. Reads the whole file (capped),
     * refuses ambiguous matches unless replace_all is set, and snapshots the
     * previous version for undo exactly like write_file.
     */
    private String editFile(JsonObject args) throws Exception {
        String path = requireString(args, "path");
        String oldText = args.has("old_text") && !args.get("old_text").isJsonNull()
            ? args.get("old_text").getAsString() : "";
        String newText = args.has("new_text") && !args.get("new_text").isJsonNull()
            ? args.get("new_text").getAsString() : "";
        boolean replaceAll = args.has("replace_all") && !args.get("replace_all").isJsonNull()
            && args.get("replace_all").getAsBoolean();
        if (oldText.isEmpty()) {
            return "Error: old_text is required and must not be empty";
        }
        File f = resolve(path);
        if (!f.isFile()) {
            return "Error: not a file: " + relPath(f) + " (use write_file to create it)";
        }
        if (isManagedConfig(f)) return managedConfigError();
        if (f.length() > MAX_EDIT_BYTES) {
            return "Error: file is too large to edit (" + f.length()
                + " bytes). Use read_file with line ranges and write_file instead.";
        }
        String content = readText(f);
        int first = content.indexOf(oldText);
        if (first < 0) {
            return "Error: old_text was not found in " + relPath(f)
                + ". Read the file again and copy the exact text, including indentation.";
        }
        int occurrences = 0;
        for (int i = content.indexOf(oldText); i >= 0; i = content.indexOf(oldText, i + 1)) {
            occurrences++;
        }
        if (occurrences > 1 && !replaceAll) {
            return "Error: old_text matches " + occurrences + " times in " + relPath(f)
                + ". Include more surrounding lines to make it unique, or pass replace_all=true.";
        }
        String updated = replaceAll
            ? content.replace(oldText, newText)
            : content.substring(0, first) + newText
                + content.substring(first + oldText.length());
        if (updated.length() > MAX_WRITE_CHARS) {
            return "Error: edited file would be too large (" + updated.length() + " chars)";
        }
        if (!requestEditApproval(f, oldText, newText)) {
            return "Error: the user rejected this change.";
        }
        String undoId = snapshotForUndo(f);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(updated.getBytes(StandardCharsets.UTF_8));
        }
        AgentFileChanges.report(f.getAbsolutePath());
        JsonObject r = new JsonObject();
        r.addProperty("ok", true);
        r.addProperty("path", relPath(f));
        r.addProperty("replacements", replaceAll ? occurrences : 1);
        if (undoId != null) r.addProperty("undoId", undoId);
        return r.toString();
    }

    /** Shows a compact before/after preview and waits for the user's decision. */
    private boolean requestEditApproval(File f, String before, String after) {
        Approval guard = approval;
        if (guard == null) return true;
        String detail = "--- " + relPath(f) + "\n\nBefore:\n" + abbreviate(before, 900)
            + "\n\nAfter:\n" + abbreviate(after, 900);
        return guard.request(Approval.KIND_EDIT, "Apply change to " + f.getName() + "?",
            detail);
    }

    private static String abbreviate(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max) + "\n…";
    }

    /** Java 8 replacement for String.repeat() (Android 11+ only). */
    private static String spaces(int count) {
        char[] chars = new char[Math.max(0, count)];
        Arrays.fill(chars, ' ');
        return new String(chars);
    }

    /** Whole-file text read with a bounded buffer (no java.nio.file on API 24). */
    private static String readText(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(
                (int) Math.min(file.length(), 64 * 1024));
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private String searchText(JsonObject args) throws Exception {
        String query = requireString(args, "query");
        String glob = optString(args, "glob", "");
        Pattern globPattern = glob.isEmpty() ? null : Pattern.compile(
            globToRegex(glob), Pattern.CASE_INSENSITIVE);
        StringBuilder out = new StringBuilder();
        int[] matches = {0};
        File root = projectRoot.getCanonicalFile();
        searchWalk(root, query.toLowerCase(Locale.ROOT), globPattern, out, matches);
        if (matches[0] == 0) return "No matches for \"" + query + "\"";
        if (matches[0] >= MAX_MATCHES) {
            out.append("… (stopped after ").append(MAX_MATCHES).append(" matches)\n");
        }
        return out.toString();
    }

    private void searchWalk(File dir, String query, Pattern glob, StringBuilder out,
                            int[] matches) {
        if (matches[0] >= MAX_MATCHES) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        Arrays.sort(children, Comparator.comparing(File::getName,
            String.CASE_INSENSITIVE_ORDER));
        for (File c : children) {
            if (matches[0] >= MAX_MATCHES) return;
            if (c.isDirectory()) {
                if (!IGNORED_DIRS.contains(c.getName())) {
                    searchWalk(c, query, glob, out, matches);
                }
                continue;
            }
            if (!c.isFile() || c.length() > MAX_SEARCH_FILE) continue;
            if (glob != null && !glob.matcher(c.getName()).matches()) continue;
            if (!looksTextual(c)) continue;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new FileInputStream(c), StandardCharsets.UTF_8))) {
                String line;
                int lineNo = 0;
                while ((line = r.readLine()) != null) {
                    lineNo++;
                    if (lineNo > 4000) break;
                    if (line.toLowerCase(Locale.ROOT).contains(query)) {
                        String trimmed = line.trim();
                        if (trimmed.length() > 200) trimmed = trimmed.substring(0, 200) + "…";
                        out.append(relPath(c)).append(':').append(lineNo).append(": ")
                            .append(trimmed).append('\n');
                        matches[0]++;
                        if (matches[0] >= MAX_MATCHES) return;
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static boolean looksTextual(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[800];
            int n = in.read(buf);
            for (int i = 0; i < n; i++) {
                if (buf[i] == 0) return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String runCommand(JsonObject args, java.util.function.Consumer<String> output)
            throws Exception {
        String command = requireString(args, "command");
        int timeout = 120;
        if (args.has("timeout_seconds") && !args.get("timeout_seconds").isJsonNull()) {
            timeout = Math.max(5, Math.min(300, args.get("timeout_seconds").getAsInt()));
        }
        if (commandRunner == null) {
            return "Error: command execution is not available in this context.";
        }
        Approval guard = approval;
        if (guard != null && !guard.request(Approval.KIND_COMMAND, "Run command?", command)) {
            return "Error: the user denied this command.";
        }
        File root = projectRoot.getCanonicalFile();
        if (!root.isDirectory()) {
            return "Error: the project folder does not exist: " + root.getPath();
        }
        CommandRunner.Result result =
            commandRunner.run(command, timeout * 1000L, output);
        StringBuilder sb = new StringBuilder();
        sb.append("$ ").append(command).append('\n');
        String out = result.output == null ? "" : result.output;
        if (!out.isEmpty()) {
            sb.append(out);
            if (!out.endsWith("\n")) sb.append('\n');
        }
        if (result.truncated) sb.append("[output truncated]\n");
        if (result.timedOut) {
            sb.append("[timed out after ").append(timeout)
                .append("s; process killed]\n");
        }
        if (result.cancelled) sb.append("[cancelled by user]\n");
        sb.append("[exit code: ").append(result.exitCode).append(']');
        return sb.toString();
    }

    /* --------------------------------------------------------------------- */
    /* Paths                                                                 */
    /* --------------------------------------------------------------------- */

    private File resolve(String path) throws Exception {
        File root = projectRoot.getCanonicalFile();
        String raw = path == null ? "" : path.trim().replace('\\', '/');
        String rootNorm = root.getPath().replace('\\', '/');
        // Accept the project's own absolute path (any casing, e.g. Windows).
        if (raw.length() >= rootNorm.length()
                && raw.regionMatches(true, 0, rootNorm, 0, rootNorm.length())) {
            raw = raw.substring(rootNorm.length());
        } else if (new File(raw).isAbsolute()) {
            // The path may be absolute through a symlink or a short name that
            // does not textually match the canonical root: resolve it first.
            File candidate = new File(raw).getCanonicalFile();
            if (candidate.equals(root)
                    || candidate.getPath().startsWith(root.getPath() + File.separator)) {
                return candidate;
            }
            // Models sometimes prefix a relative path with "/": fall through.
            while (raw.startsWith("/")) raw = raw.substring(1);
        }
        while (raw.startsWith("/")) raw = raw.substring(1);
        while (raw.startsWith("./")) raw = raw.substring(2);
        File f = raw.isEmpty() ? root : new File(root, raw);
        File canon = f.getCanonicalFile();
        if (!canon.equals(root)
                && !canon.getPath().startsWith(root.getPath() + File.separator)) {
            throw new IllegalArgumentException("path is outside the project: " + path);
        }
        return canon;
    }

    private String relPath(File f) {
        try {
            String rootPath = projectRoot.getCanonicalPath();
            String p = f.getCanonicalPath();
            if (p.equals(rootPath)) return ".";
            if (p.startsWith(rootPath + File.separator)) {
                return p.substring(rootPath.length() + 1).replace(File.separatorChar, '/');
            }
            return p.replace(File.separatorChar, '/');
        } catch (Exception e) {
            return f.getName();
        }
    }

    /* --------------------------------------------------------------------- */
    /* Helpers                                                               */
    /* --------------------------------------------------------------------- */

    private static String requireString(JsonObject args, String key) {
        if (!args.has(key) || args.get(key).isJsonNull()) {
            throw new IllegalArgumentException("missing required argument '" + key + "'");
        }
        return args.get(key).getAsString();
    }

    private static String optString(JsonObject args, String key, String def) {
        if (!args.has(key) || args.get(key).isJsonNull()) return def;
        return args.get(key).getAsString();
    }

    private static String globToRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '*': sb.append("[^/]*"); break;
                case '?': sb.append("[^/]"); break;
                case '.': sb.append("\\."); break;
                case '(': case ')': case '[': case ']': case '{': case '}':
                case '+': case '^': case '$': case '|': case '\\':
                    sb.append('\\').append(c); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String sanitize(String name) {
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static void copy(File from, File to) throws Exception {
        try (FileInputStream in = new FileInputStream(from);
             FileOutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    /** Restores a snapshot saved by write_file, or removes a created file. */
    public static String undo(File projectRoot, File undoFile, String relPath,
                              boolean created) throws Exception {
        File target = new File(projectRoot, relPath);
        if (created) {
            boolean deleted = target.delete();
            AgentFileChanges.report(target.getAbsolutePath());
            return deleted ? "Deleted " + relPath : "Could not delete " + relPath;
        }
        if (undoFile == null || !undoFile.isFile()) return "No snapshot to restore";
        try (FileInputStream in = new FileInputStream(undoFile);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        AgentFileChanges.report(target.getAbsolutePath());
        return "Restored " + relPath;
    }
}
