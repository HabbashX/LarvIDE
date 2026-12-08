package com.larv.ide.infrastructure.projectconfig;

import com.habbashx.larvey.api.Larvey;
import com.larv.ide.infrastructure.project.ProjectRecognizer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Reads, caches and writes {@code larv_config/config.larvey}.
 *
 * <p>Pure Java except for the optional error reporter, so it is unit-testable.
 * The file is self-healing: if it disappears, the cached (or default) config is
 * written back the next time the project is used. A broken file is never
 * overwritten: the defaults are used and the error is reported instead.</p>
 */
public final class ProjectConfigStore {

    public static final String DIR_NAME = "larv_config";
    public static final String FILE_NAME = "config.larvey";

    private static final Map<String, ProjectConfig> CACHE = new ConcurrentHashMap<>();
    private static volatile BiConsumer<File, String> errorReporter;

    private ProjectConfigStore() {
    }

    /** Receives (projectRoot, message) for parse or write problems. */
    public static void setErrorReporter(BiConsumer<File, String> reporter) {
        errorReporter = reporter;
    }

    public static File configFile(File projectRoot) {
        if (projectRoot == null) return null;
        return new File(new File(projectRoot, DIR_NAME), FILE_NAME);
    }

    public static File configDir(File projectRoot) {
        return projectRoot == null ? null : new File(projectRoot, DIR_NAME);
    }

    /** True for the managed config file (used to make the editor read-only). */
    public static boolean isConfigFile(File file) {
        if (file == null) return false;
        return FILE_NAME.equals(file.getName()) && file.getParentFile() != null
            && DIR_NAME.equals(file.getParentFile().getName());
    }

    /** True when {@code file} is the config file or lives in its folder. */
    public static boolean isProtectedPath(File projectRoot, File file) {
        if (file == null) return false;
        try {
            File protectedDir = new File(projectRoot, DIR_NAME).getCanonicalFile();
            File target = file.getCanonicalFile();
            return target.equals(protectedDir)
                || target.getPath().startsWith(protectedDir.getPath() + File.separator);
        } catch (Exception e) {
            // Fall back to the path shape when canonicalization fails.
            String path = file.getAbsolutePath().replace('\\', '/');
            return path.contains("/" + DIR_NAME + "/") || path.endsWith("/" + DIR_NAME);
        }
    }

    /** Cached config, parsing and (when the file is gone) recreating it. */
    public static ProjectConfig load(File projectRoot) {
        if (projectRoot == null) return new ProjectConfig();
        String key = projectRoot.getAbsolutePath();
        ProjectConfig cached = CACHE.get(key);
        if (cached != null) return cached;

        synchronized (ProjectConfigStore.class) {
            cached = CACHE.get(key);
            if (cached != null) return cached;

            ProjectConfig config;
            File file = configFile(projectRoot);
            if (file != null && file.isFile()) {
                try {
                    String source = readText(file);
                    rejectUnsafeFunctions(source);
                    config = Larvey.parse(source).map(ProjectConfig.class);
                    config = config == null ? defaults(projectRoot) : config.sanitized();
                } catch (Exception e) {
                    // Never destroy the user's file on a parse error.
                    report(projectRoot, "config.larvey: " + shortMessage(e)
                        + " - using defaults");
                    config = defaults(projectRoot);
                }
            } else {
                config = defaults(projectRoot);
                if (projectRoot.isDirectory()) {
                    save(projectRoot, config);
                }
            }
            CACHE.put(key, config);
            return config;
        }
    }

    /** Cached value only, or null: lets UI code avoid disk work on the main thread. */
    public static ProjectConfig cached(File projectRoot) {
        return projectRoot == null ? null : CACHE.get(projectRoot.getAbsolutePath());
    }

    public static void invalidate(File projectRoot) {
        if (projectRoot != null) CACHE.remove(projectRoot.getAbsolutePath());
    }

    /** Parses again from disk, reporting errors like {@link #load}. */
    public static ProjectConfig reload(File projectRoot) {
        invalidate(projectRoot);
        return load(projectRoot);
    }

    /** Serializes and atomically replaces the config file. */
    public static boolean save(File projectRoot, ProjectConfig config) {
        if (projectRoot == null || config == null) return false;
        File file = configFile(projectRoot);
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            report(projectRoot, "Cannot create " + dir);
            return false;
        }
        ProjectConfig clean = config.sanitized();
        try {
            String text = serialize(clean);
            File tmp = new File(dir, FILE_NAME + ".tmp");
            writeText(tmp, text);
            if (!tmp.renameTo(file)) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                if (!tmp.renameTo(file)) throw new IOException("Cannot replace " + file);
            }
            CACHE.put(projectRoot.getAbsolutePath(), clean);
            return true;
        } catch (Exception e) {
            report(projectRoot, "Cannot save config.larvey: " + shortMessage(e));
            return false;
        }
    }

    /** A config derived from what the project actually contains. */
    public static ProjectConfig defaults(File projectRoot) {
        ProjectConfig config = new ProjectConfig();
        if (projectRoot == null) return config;
        config.name = projectRoot.getName();
        ProjectRecognizer.Detection detection =
            ProjectRecognizer.detect(projectRoot, null);
        config.language = languageId(detection.primaryLanguage);
        config.build.entry = detection.entryFile == null ? "" : detection.entryFile;
        config.build.tool = detectBuildTool(projectRoot);
        String server = serverForLanguage(config.language);
        if (server != null) config.lsp.servers.add(server);
        return config;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Larvey's serializer writes the bean at the root without its
     * {@code @LarveyConfig} block, which the parser then cannot read back.
     * Wrapping the body in the annotation's block name makes save/load a true
     * round trip.
     */
    private static String serialize(ProjectConfig config) {
        String body = Larvey.write(config);
        com.habbashx.larvey.annotations.LarveyConfig annotation =
            ProjectConfig.class.getAnnotation(
                com.habbashx.larvey.annotations.LarveyConfig.class);
        String block = annotation == null ? "" : annotation.value();
        if (block == null || block.trim().isEmpty()) return body;
        StringBuilder out = new StringBuilder(block.trim()).append(" {\n");
        for (String line : body.split("\n", -1)) {
            if (!line.isEmpty()) out.append("    ").append(line);
            out.append('\n');
        }
        if (out.charAt(out.length() - 1) == '\n') out.setLength(out.length() - 1);
        out.append("\n}\n");
        return out.toString();
    }

    private static void rejectUnsafeFunctions(String source) {
        // Project files can come from anywhere: never let them read the host
        // environment, system properties or arbitrary files through Larvey.
        String[] blocked = {"file(", "sys(", "property(", "env("};
        String lower = source == null ? "" : source.toLowerCase(java.util.Locale.ROOT);
        for (String name : blocked) {
            if (lower.contains(name)) {
                throw new IllegalArgumentException(
                    "the function " + name.substring(0, name.length() - 1)
                        + "() is not allowed in a project config");
            }
        }
    }

    private static String languageId(String recognizerLanguage) {
        if (recognizerLanguage == null) return "";
        switch (recognizerLanguage) {
            case ProjectRecognizer.JAVA: return "java";
            case ProjectRecognizer.PYTHON: return "python";
            case ProjectRecognizer.JAVASCRIPT: return "javascript";
            case ProjectRecognizer.HTML: return "html";
            case ProjectRecognizer.CSS: return "css";
            case ProjectRecognizer.CPP: return "cpp";
            case ProjectRecognizer.SQL: return "sql";
            default: return recognizerLanguage.toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** The LSP id that serves a language, or null when nothing applies. */
    public static String serverForLanguage(String language) {
        if (language == null) return null;
        switch (language) {
            case "java": return "java";
            case "python": return "python";
            case "c": case "cpp": return "cpp";
            case "javascript": case "typescript": return "typescript";
            case "html": return "html";
            case "css": return "css";
            case "sql": return "sql";
            case "go": return "go";
            case "rust": return "rust";
            case "php": return "php";
            case "ruby": return "ruby";
            case "lua": return "lua";
            case "shell": case "bash": return "bash";
            case "json": return "json";
            case "yaml": return "yaml";
            default: return null;
        }
    }

    private static String detectBuildTool(File root) {
        if (new File(root, "build.gradle").isFile()
            || new File(root, "build.gradle.kts").isFile()) return "gradle";
        if (new File(root, "pom.xml").isFile()) return "maven";
        if (new File(root, "CMakeLists.txt").isFile()) return "cmake";
        if (new File(root, "Makefile").isFile()) return "make";
        if (new File(root, "package.json").isFile()) return "npm";
        if (new File(root, "Cargo.toml").isFile()) return "cargo";
        return "none";
    }

    private static void report(File projectRoot, String message) {
        BiConsumer<File, String> reporter = errorReporter;
        if (reporter != null) reporter.accept(projectRoot, message);
    }

    private static String shortMessage(Exception e) {
        String message = e.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return e.getClass().getSimpleName();
        }
        return message.length() > 300 ? message.substring(0, 300) + "…" : message;
    }

    private static String readText(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(
                (int) Math.min(file.length(), 64 * 1024));
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeText(File file, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
