package com.larv.ide.infrastructure.buildtools;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.larv.ide.infrastructure.projectconfig.ProjectConfig;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Detects the project's build tool and the tasks it can run.
 *
 * <p>Pure Java: the tool comes from {@code config.larvey} when it names one,
 * otherwise from the files on disk. Commands run in the project root inside the
 * Linux environment.</p>
 */
public final class BuildTaskProvider {

    /** One runnable task: a label and the shell command it executes. */
    public static final class Task {
        public final String title;
        public final String command;
        public final String group;

        public Task(String title, String command, String group) {
            this.title = title;
            this.command = command;
            this.group = group;
        }
    }

    private static final int MAX_MAKE_TARGETS = 12;

    private BuildTaskProvider() {
    }

    /** The tool to use: config first, then files. Never null ("none"). */
    public static String detectTool(File root, ProjectConfig config) {
        if (root == null) return "none";
        String fromConfig = config == null || config.build == null
            ? "none" : config.build.tool;
        if (fromConfig != null && !fromConfig.isEmpty() && !"none".equals(fromConfig)) {
            return fromConfig;
        }
        if (new File(root, "build.gradle").isFile()
            || new File(root, "build.gradle.kts").isFile()) return "gradle";
        if (new File(root, "pom.xml").isFile()) return "maven";
        if (new File(root, "package.json").isFile()) return "npm";
        if (new File(root, "Cargo.toml").isFile()) return "cargo";
        if (new File(root, "CMakeLists.txt").isFile()) return "cmake";
        if (new File(root, "Makefile").isFile()) return "make";
        return "none";
    }

    public static List<Task> tasks(File root, ProjectConfig config) {
        List<Task> tasks = new ArrayList<>();
        if (root == null) return tasks;
        String tool = detectTool(root, config);
        switch (tool) {
            case "gradle": {
                String gradle = new File(root, "gradlew").isFile()
                    ? "sh gradlew" : "gradle";
                tasks.add(new Task("Build", gradle + " build", tool));
                tasks.add(new Task("Assemble", gradle + " assemble", tool));
                tasks.add(new Task("Test", gradle + " test", tool));
                tasks.add(new Task("Clean", gradle + " clean", tool));
                break;
            }
            case "maven": {
                String maven = new File(root, "mvnw").isFile() ? "sh mvnw" : "mvn";
                tasks.add(new Task("Compile", maven + " compile", tool));
                tasks.add(new Task("Test", maven + " test", tool));
                tasks.add(new Task("Package", maven + " package", tool));
                tasks.add(new Task("Clean", maven + " clean", tool));
                break;
            }
            case "npm": {
                JsonObject scripts = readNpmScripts(new File(root, "package.json"));
                if (scripts != null) {
                    for (Map.Entry<String, JsonElement> entry : scripts.entrySet()) {
                        if (entry.getValue() == null || !entry.getValue().isJsonPrimitive()) {
                            continue;
                        }
                        tasks.add(new Task("npm run " + entry.getKey(),
                            "npm run " + entry.getKey(), tool));
                    }
                } else {
                    tasks.add(new Task("Install dependencies", "npm install", tool));
                }
                break;
            }
            case "cargo": {
                tasks.add(new Task("Build", "cargo build", tool));
                tasks.add(new Task("Run", "cargo run", tool));
                tasks.add(new Task("Test", "cargo test", tool));
                tasks.add(new Task("Check", "cargo check", tool));
                break;
            }
            case "cmake": {
                tasks.add(new Task("Configure", "cmake -S . -B build", tool));
                tasks.add(new Task("Build", "cmake --build build -j2", tool));
                break;
            }
            case "make": {
                for (String target : makeTargets(new File(root, "Makefile"))) {
                    tasks.add(new Task("make " + target, "make " + target, tool));
                }
                if (tasks.isEmpty()) tasks.add(new Task("Build", "make", tool));
                break;
            }
            default:
                break;
        }
        return tasks;
    }

    private static JsonObject readNpmScripts(File packageJson) {
        if (packageJson == null || !packageJson.isFile()) return null;
        try {
            String text = readText(packageJson, 256 * 1024);
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            if (!root.has("scripts") || !root.get("scripts").isJsonObject()) return null;
            return root.getAsJsonObject("scripts");
        } catch (Exception e) {
            return null;
        }
    }

    private static final Pattern MAKE_TARGET =
        Pattern.compile("^([A-Za-z0-9][A-Za-z0-9_.-]*)\\s*:(?!=)");

    static List<String> makeTargets(File makefile) {
        Set<String> targets = new LinkedHashSet<>();
        if (makefile == null || !makefile.isFile()) return new ArrayList<>();
        try {
            String text = readText(makefile, 64 * 1024);
            for (String line : text.split("\\r?\\n")) {
                if (targets.size() >= MAX_MAKE_TARGETS) break;
                Matcher m = MAKE_TARGET.matcher(line);
                if (m.find()) {
                    String target = m.group(1);
                    // Skip internal/phony noise and common file targets.
                    if (target.startsWith(".")) continue;
                    if (target.contains("%")) continue;
                    targets.add(target);
                }
            }
        } catch (Exception ignored) {
        }
        return new ArrayList<>(targets);
    }

    private static String readText(File file, int maxBytes) throws Exception {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] data = new byte[(int) Math.min(file.length(), maxBytes)];
            int offset = 0;
            int n;
            while (offset < data.length
                && (n = in.read(data, offset, data.length - offset)) > 0) {
                offset += n;
            }
            return new String(data, 0, offset, StandardCharsets.UTF_8);
        }
    }
}
