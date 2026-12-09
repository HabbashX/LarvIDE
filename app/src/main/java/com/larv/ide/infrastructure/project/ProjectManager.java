package com.larv.ide.infrastructure.project;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;

import com.larv.ide.infrastructure.buildtools.BuildTool;
import com.larv.ide.infrastructure.model.FileNode;
import com.larv.ide.infrastructure.model.Project;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ProjectManager {
    private static final String TAG = "ProjectManager";
    private static final String PROJECTS_DIR_NAME = "JavaProjects";

    private final Context context;
    private final com.larv.ide.infrastructure.concurrent.IOExecutor executor;
    private final com.larv.ide.infrastructure.io.FileIOManager fileIO;
    /** When false, C/C++ file creation is hidden (needs embedded Linux runtime). */
    private static volatile boolean cppEnabled = false;

    public static void setCppEnabled(boolean enabled) { cppEnabled = enabled; }
    public static boolean isCppEnabled() { return cppEnabled; }

    public static boolean isCppFileName(String name) {
        String lower = name.toLowerCase();
        return lower.endsWith(".c") || lower.endsWith(".cpp") || lower.endsWith(".cc")
            || lower.endsWith(".h") || lower.endsWith(".hpp");
    }

    private final File projectsRootDir;
    private Project currentProject;
    private OnProjectChangeListener listener;

    public interface OnProjectChangeListener {
        void onProjectOpened(Project project);
        void onProjectClosed();
        void onFileTreeUpdated(List<FileNode> rootNodes);
        void onError(String message);
    }

    public ProjectManager(Context context) {
        this(context, new com.larv.ide.infrastructure.concurrent.IOExecutor(1));
    }

    /**
     * @param executor I/O executor owned by the caller (e.g. TaskScheduler);
     *                 the caller is responsible for shutting it down.
     */
    public ProjectManager(Context context, com.larv.ide.infrastructure.concurrent.IOExecutor executor) {
        this.context = context;
        this.executor = executor;
        com.larv.ide.infrastructure.performance.MemoryConfig memoryConfig =
            com.larv.ide.infrastructure.performance.MemoryConfig.forContext(context);
        this.fileIO = new com.larv.ide.infrastructure.io.FileIOManager(
            executor,
            new com.larv.ide.infrastructure.io.FileCache(32, memoryConfig.textCacheChars()),
            800,
            new com.larv.ide.infrastructure.performance.PerformanceMonitor());
        File sharedRoot = new File(android.os.Environment.getExternalStorageDirectory(), "LarvIDE/projects");
        boolean sharedOk = (sharedRoot.mkdirs() || sharedRoot.isDirectory());
        if (!sharedOk) {
            Log.w(TAG, "Shared workspace unavailable, using app-internal projects dir");
            sharedRoot = new File(context.getExternalFilesDir(null), PROJECTS_DIR_NAME);
            sharedRoot.mkdirs();
        }
        this.projectsRootDir = sharedRoot;
        if (sharedOk) {
            migrateLegacyProjects(context, sharedRoot);
        }
    }

    public void setListener(OnProjectChangeListener listener) {
        this.listener = listener;
    }

    public File getProjectsRootDir() {
        return projectsRootDir;
    }

    /** Debug-only I/O metrics for the last session. */
    public String performanceSnapshot() {
        return fileIO.performanceSnapshot();
    }

    public List<Project> getProjects() {
        List<Project> projects = new ArrayList<>();
        File[] dirs = projectsRootDir.listFiles(File::isDirectory);
        if (dirs != null) {
            for (File dir : dirs) {
                projects.add(new Project(dir.getName(), dir.getAbsolutePath()));
            }
        }
        return projects;
    }


    private void migrateLegacyProjects(Context context, File newRoot) {
        try {
            File legacy = new File(context.getExternalFilesDir(null), PROJECTS_DIR_NAME);
            if (!legacy.isDirectory()) return;
            android.content.SharedPreferences sp =
                context.getSharedPreferences("larv_ide", Context.MODE_PRIVATE);
            if (sp.getBoolean("legacy_projects_migrated", false)) return;
            File[] dirs = legacy.listFiles(File::isDirectory);
            if (dirs != null) {
                for (File dir : dirs) {
                    File target = new File(newRoot, dir.getName());
                    if (target.exists()) continue;
                    copyTree(dir, target);
                }
            }
            sp.edit().putBoolean("legacy_projects_migrated", true).apply();
            Log.i(TAG, "Legacy projects migrated to shared workspace");
        } catch (Exception e) {
            Log.w(TAG, "Project migration skipped: " + e.getMessage());
        }
    }

    private static void copyTree(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.mkdirs() && !dst.isDirectory()) throw new IOException("mkdir failed: " + dst);
            File[] children = src.listFiles();
            if (children == null) return;
            for (File c : children) copyTree(c, new File(dst, c.getName()));
        } else {
            try (FileInputStream in = new FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        }
    }
    public void createProject(String name, OnProjectCreatedCallback callback) {
        createProject(name, "Main.java", callback);
    }

    /**
     * Create a project scaffolded for a language. {@code entryName} may be
     * null/empty for a bare empty project (no entry file, no toolchain).
     * The entry file name is returned to the caller for auto-open via
     * {@link OnProjectCreatedCallback#onCreated(Project)} + pending entry.
     */
    public void createProject(String name, String entryName,
                              OnProjectCreatedCallback callback) {
        createProject(name, entryName, null, callback);
    }

    /**
     * Create a project scaffolded for a language and build tool. The entry
     * file is written first, then the build file ({@code build.gradle},
     * {@code pom.xml}, {@code CMakeLists.txt}, ...) when the tool declares one.
     */
    public void createProject(String name, String entryName, BuildTool buildTool,
                              OnProjectCreatedCallback callback) {
        executor.execute(() -> {
            File projectDir = new File(projectsRootDir, sanitizeFileName(name));
            if (projectDir.exists()) {
                int i = 1;
                while (true) {
                    File newDir = new File(projectsRootDir, sanitizeFileName(name) + "_" + i);
                    if (!newDir.exists()) {
                        projectDir = newDir;
                        break;
                    }
                    i++;
                }
            }

            boolean success = projectDir.mkdirs();
            if (success) {
                if (entryName != null && !entryName.trim().isEmpty()) {
                    if (isCppFileName(entryName) && !cppEnabled) {
                        if (callback != null) {
                            callback.onError("C/C++ needs the Linux runtime — "
                                + "download it from Settings → Linux Environment first");
                        }
                        return;
                    }
                    File entryFile = new File(projectDir, entryName);
                    try (FileOutputStream fos = new FileOutputStream(entryFile)) {
                        fos.write(templateFor(entryName).getBytes("UTF-8"));
                    } catch (IOException e) {
                        Log.e(TAG, "Failed to create " + entryName, e);
                    }
                }
                if (buildTool != null && buildTool.buildFileName != null) {
                    File buildFile = new File(projectDir, buildTool.buildFileName);
                    if (!buildFile.exists()) {
                        try (FileOutputStream fos = new FileOutputStream(buildFile)) {
                            fos.write(buildFileFor(buildTool, projectDir.getName(), entryName)
                                .getBytes("UTF-8"));
                        } catch (IOException e) {
                            Log.e(TAG, "Failed to create " + buildTool.buildFileName, e);
                        }
                    }
                }

                // No larvbuild.json: Run auto-detects language + entry from the
                // project (active tab wins). Users who need args/stdin can add
                // one manually — see LarvBuildParser.
                Project project = new Project(projectDir.getName(), projectDir.getAbsolutePath());
                if (callback != null) {
                    callback.onCreated(project);
                }
            } else {
                if (callback != null) {
                    callback.onError("Failed to create project directory");
                }
            }
        });
    }

    /** Content of the scaffold file owned by a build tool. */
    static String buildFileFor(BuildTool tool, String projectName, String entryName) {
        String safeName = sanitizeModuleName(projectName);
        String entry = entryName == null || entryName.isEmpty() ? "main" : entryName;
        switch (tool.kind) {
            case GRADLE:
                return "plugins {\n    id 'application'\n}\n\n"
                    + "repositories {\n    mavenCentral()\n}\n\n"
                    + "application {\n    mainClass = 'Main'\n}\n";
            case MAVEN:
                return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                    + "<project xmlns=\"http://maven.apache.org/POM/4.0.0\"\n"
                    + "         xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n"
                    + "         xsi:schemaLocation=\"http://maven.apache.org/POM/4.0.0 "
                    + "http://maven.apache.org/xsd/maven-4.0.0.xsd\">\n"
                    + "    <modelVersion>4.0.0</modelVersion>\n"
                    + "    <groupId>com.larv</groupId>\n"
                    + "    <artifactId>" + safeName + "</artifactId>\n"
                    + "    <version>1.0</version>\n"
                    + "    <properties>\n"
                    + "        <maven.compiler.release>17</maven.compiler.release>\n"
                    + "    </properties>\n"
                    + "</project>\n";
            case CMAKE:
                return "cmake_minimum_required(VERSION 3.10)\n"
                    + "project(" + safeName + " CXX)\n\n"
                    + "set(CMAKE_CXX_STANDARD 17)\n"
                    + "add_executable(" + safeName + " " + entry + ")\n";
            case MAKE:
                return "CXX ?= clang++\nCXXFLAGS ?= -std=c++17 -O2 -Wall\n\n"
                    + "all: " + safeName + "\n\n"
                    + safeName + ": " + entry + "\n\t$(CXX) $(CXXFLAGS) "
                    + entry + " -o " + safeName + "\n\n"
                    + "clean:\n\trm -f " + safeName + "\n";
            case PACKAGE_JSON:
                return "{\n"
                    + "  \"name\": \"" + safeName + "\",\n"
                    + "  \"version\": \"1.0.0\",\n"
                    + "  \"private\": true,\n"
                    + "  \"scripts\": {\n"
                    + "    \"start\": \"node " + entry + "\"\n"
                    + "  }\n"
                    + "}\n";
            case CARGO:
                return "[package]\n"
                    + "name = \"" + safeName + "\"\n"
                    + "version = \"0.1.0\"\n"
                    + "edition = \"2021\"\n\n"
                    + "[[bin]]\n"
                    + "name = \"" + safeName + "\"\n"
                    + "path = \"" + entry + "\"\n";
            case GO_MOD:
                return "module " + safeName + "\n\ngo 1.22\n";
            case COMPOSER:
                return "{\n"
                    + "  \"name\": \"larv/" + safeName + "\",\n"
                    + "  \"description\": \"\",\n"
                    + "  \"require\": {}\n"
                    + "}\n";
            case UV:
                return "[project]\n"
                    + "name = \"" + safeName + "\"\n"
                    + "version = \"0.1.0\"\n"
                    + "requires-python = \">=3.10\"\n"
                    + "dependencies = []\n";
            case PUBSPEC:
                return "name: " + safeName + "\n"
                    + "description: A Dart project created with Larv Code.\n"
                    + "publish_to: 'none'\n"
                    + "version: 1.0.0\n\n"
                    + "environment:\n"
                    + "  sdk: '>=3.0.0 <4.0.0'\n";
            case SWIFT_PACKAGE:
                return "// swift-tools-version:5.9\n"
                    + "import PackageDescription\n\n"
                    + "let package = Package(\n"
                    + "    name: \"" + safeName + "\",\n"
                    + "    targets: [\n"
                    + "        .executableTarget(name: \"" + safeName + "\")\n"
                    + "    ]\n"
                    + ")\n";
            case ZIG:
                return "const std = @import(\"std\");\n\n"
                    + "pub fn build(b: *std.Build) void {\n"
                    + "    const target = b.standardTargetOptions(.{});\n"
                    + "    const optimize = b.standardOptimizeOption(.{});\n"
                    + "    const exe = b.addExecutable(.{\n"
                    + "        .name = \"" + safeName + "\",\n"
                    + "        .root_source_file = b.path(\"" + entry + "\"),\n"
                    + "        .target = target,\n"
                    + "        .optimize = optimize,\n"
                    + "    });\n"
                    + "    b.installArtifact(exe);\n"
                    + "}\n";
            default:
                return "";
        }
    }

    private static String sanitizeModuleName(String name) {
        if (name == null || name.trim().isEmpty()) return "app";
        String cleaned = name.trim().replaceAll("[^a-zA-Z0-9_.-]", "_");
        if (!cleaned.isEmpty() && Character.isDigit(cleaned.charAt(0))) {
            cleaned = "app_" + cleaned;
        }
        return cleaned.isEmpty() ? "app" : cleaned;
    }

    public void openProject(Project project) {
        com.larv.ide.infrastructure.logging.AppLog.i("Project",
            "Opened " + project.getName() + " at " + project.getPath());
        executor.execute(() -> {
            currentProject = project;
            // Load (and if needed recreate) larv_config before the UI syncs LSP.
            com.larv.ide.infrastructure.projectconfig.ProjectConfigStore
                .load(project.getRootDir());
            List<FileNode> rootNodes = buildFileTree(project.getRootDir());
            if (listener != null) {
                listener.onProjectOpened(project);
                listener.onFileTreeUpdated(rootNodes);
            }
        });
    }

    public void closeProject() {
        com.larv.ide.infrastructure.logging.AppLog.i("Project", "Project closed");
        currentProject = null;
        if (listener != null) {
            listener.onProjectClosed();
        }
    }

    public Project getCurrentProject() {
        return currentProject;
    }

    public void createFile(String parentPath, String fileName, OnFileOperationCallback callback) {
        executor.execute(() -> {
            File parentDir = new File(parentPath);
            if (!parentDir.exists() || !parentDir.isDirectory()) {
                if (callback != null) callback.onError("Invalid parent directory");
                return;
            }

            if (isCppFileName(fileName) && !cppEnabled) {
                if (callback != null) callback.onError(
                    "C/C++ needs the Linux runtime — download it from Settings → Linux Environment first");
                return;
            }
            // Create exactly what the user typed — never force an extension.
            final String finalFileName = fileName;
            File newFile = new File(parentDir, finalFileName);
            if (newFile.exists()) {
                if (callback != null) callback.onError("File already exists");
                return;
            }

            String content = templateFor(finalFileName);

            try (FileOutputStream fos = new FileOutputStream(newFile)) {
                fos.write(content.getBytes("UTF-8"));
                if (callback != null) callback.onSuccess(newFile);
            } catch (IOException e) {
                Log.e(TAG, "Failed to create file", e);
                if (callback != null) callback.onError("Failed to create file: " + e.getMessage());
            }
        });
    }

    public static String templateFor(String fileName) {
        String lower = fileName.toLowerCase();
        String base = fileName.contains(".") ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;
        if (lower.endsWith(".py")) {
            return "def main():\n    print(\"Hello from Larv Code!\")\n\n\nif __name__ == \"__main__\":\n    main()\n";
        }
        if (lower.endsWith(".js")) {
            return "function main() {\n    console.log(\"Hello from Larv Code!\");\n}\n\nmain();\n";
        }
        if (lower.endsWith(".html") || lower.endsWith(".htm")) {
            return "<!DOCTYPE html>\n<html>\n<head>\n    <meta charset=\"utf-8\">\n"
                + "    <title>" + base + "</title>\n</head>\n<body>\n    <h1>Hello from Larv Code!</h1>\n"
                + "    <p>Edit this page and hit Run.</p>\n</body>\n</html>\n";
        }
        if (lower.endsWith(".css")) {
            return "body {\n    font-family: sans-serif;\n    background: #191a1c;\n    color: #bcbec4;\n}\n";
        }
        if (lower.endsWith(".json")) {
            return "{\n    \n}\n";
        }
        if (lower.endsWith(".java")) {
            return "public class " + base + " {\n    public static void main(String[] args) {\n"
                + "        System.out.println(\"Hello from Larv Code!\");\n    }\n}\n";
        }
        if (lower.endsWith(".c") || lower.endsWith(".cpp") || lower.endsWith(".cc")) {
            return "#include <iostream>\n\nint main() {\n    std::cout << \"Hello from Larv Code!\" << std::endl;\n    return 0;\n}\n";
        }
        if (lower.endsWith(".h") || lower.endsWith(".hpp")) {
            return "#pragma once\n";
        }
        if (lower.endsWith(".kt")) {
            return "fun main() {\n    println(\"Hello from Larv Code!\")\n}\n";
        }
        if (lower.endsWith(".rs")) {
            return "fn main() {\n    println!(\"Hello from Larv Code!\");\n}\n";
        }
        if (lower.endsWith(".go")) {
            return "package main\n\nimport \"fmt\"\n\nfunc main() {\n    fmt.Println(\"Hello from Larv Code!\")\n}\n";
        }
        if (lower.endsWith(".rb")) {
            return "puts \"Hello from Larv Code!\"\n";
        }
        if (lower.endsWith(".ts")) {
            return "function main(): void {\n    console.log(\"Hello from Larv Code!\");\n}\n\nmain();\n";
        }
        if (lower.endsWith(".php")) {
            return "<?php\necho \"Hello from Larv Code!\\n\";\n";
        }
        if (lower.endsWith(".pl")) {
            return "use strict;\nuse warnings;\n\nprint \"Hello from Larv Code!\\n\";\n";
        }
        if (lower.endsWith(".lua")) {
            return "print(\"Hello from Larv Code!\")\n";
        }
        if (lower.endsWith(".swift")) {
            return "print(\"Hello from Larv Code!\")\n";
        }
        if (lower.endsWith(".dart")) {
            return "void main() {\n    print('Hello from Larv Code!');\n}\n";
        }
        if (lower.endsWith(".scala")) {
            return "object Main extends App {\n    println(\"Hello from Larv Code!\")\n}\n";
        }
        if (lower.endsWith(".groovy")) {
            return "println 'Hello from Larv Code!'\n";
        }
        if (lower.endsWith(".exs") || lower.endsWith(".ex")) {
            return "IO.puts(\"Hello from Larv Code!\")\n";
        }
        if (lower.endsWith(".hs")) {
            return "main :: IO ()\nmain = putStrLn \"Hello from Larv Code!\"\n";
        }
        if (lower.endsWith(".zig")) {
            return "const std = @import(\"std\");\n\n"
                + "pub fn main() !void {\n"
                + "    std.debug.print(\"Hello from Larv Code!\\n\", .{});\n}\n";
        }
        if (lower.endsWith(".nim")) {
            return "echo \"Hello from Larv Code!\"\n";
        }
        if (lower.endsWith(".md")) {
            return "# " + base + "\n\n";
        }
        if (lower.endsWith(".xml")) {
            return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<root>\n    \n</root>\n";
        }
        if (lower.endsWith(".sql")) {
            return "-- Larv Code SQL script\n"
                + "-- Run: Database menu (SQLite file or PostgreSQL connection)\n\n"
                + "CREATE TABLE IF NOT EXISTS notes (\n"
                + "    id INTEGER PRIMARY KEY,\n"
                + "    title TEXT NOT NULL\n"
                + ");\n\n"
                + "INSERT INTO notes (title) VALUES ('Hello from Larv Code!');\n\n"
                + "SELECT * FROM notes;\n";
        }
        return "";
    }

    public void createFolder(String parentPath, String folderName, OnFileOperationCallback callback) {
        executor.execute(() -> {
            try {
                if (folderName == null || folderName.trim().isEmpty()) {
                    if (callback != null) callback.onError("Folder name cannot be empty");
                    return;
                }

                File parentDir = new File(parentPath);
                if (!parentDir.exists() || !parentDir.isDirectory()) {
                    if (callback != null) callback.onError("Invalid parent directory");
                    return;
                }

                File newFolder = new File(parentDir, folderName.trim());
                if (newFolder.exists()) {
                    if (callback != null) callback.onError("Folder already exists");
                    return;
                }

                if (newFolder.mkdirs()) {
                    if (callback != null) callback.onSuccess(newFolder);
                } else {
                    if (callback != null) callback.onError("Failed to create folder");
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed to create folder", e);
                if (callback != null) callback.onError("Failed to create folder: " + e.getMessage());
            }
        });
    }

    /** larv_config is managed by the configuration editor, not the file tree. */
    private boolean refuseProtected(File file, OnFileOperationCallback callback) {
        File root = currentProject == null ? null : currentProject.getRootDir();
        if (!com.larv.ide.infrastructure.projectconfig.ProjectConfigStore
            .isProtectedPath(root, file)) {
            return false;
        }
        if (callback != null) {
            callback.onError("larv_config is managed by the configuration editor");
        }
        return true;
    }

    public void deleteFile(File file, OnFileOperationCallback callback) {
        if (refuseProtected(file, callback)) return;
        executor.execute(() -> {
            try {
                if (file.isDirectory()) {
                    deleteRecursive(file);
                } else {
                    boolean deleted = file.delete();
                    if (!deleted) throw new IOException("Delete failed");
                }
                if (callback != null) callback.onSuccess(file);
            } catch (IOException e) {
                Log.e(TAG, "Failed to delete file", e);
                if (callback != null) callback.onError("Failed to delete: " + e.getMessage());
            }
        });
    }

    private void deleteRecursive(File file) throws IOException {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        if (!file.delete()) {
            throw new IOException("Failed to delete: " + file.getAbsolutePath());
        }
    }

    public void renameFile(File file, String newName, OnFileOperationCallback callback) {
        if (refuseProtected(file, callback)) return;
        executor.execute(() -> {
            // Rename to exactly what the user typed — never force an extension.
            final String finalName = newName;

            File newFile = new File(file.getParent(), finalName);
            if (newFile.exists()) {
                if (callback != null) callback.onError("File already exists");
                return;
            }

            boolean renamed = file.renameTo(newFile);
            if (renamed) {
                if (fileIO != null) {
                    fileIO.invalidate(file.getAbsolutePath());
                    fileIO.invalidate(newFile.getAbsolutePath());
                }
                if (callback != null) callback.onSuccess(newFile);
            } else {
                if (callback != null) callback.onError("Failed to rename");
            }
        });
    }

    public void moveFile(File source, File targetDir, OnFileOperationCallback callback) {
        if (refuseProtected(source, callback)) return;
        File root = currentProject == null ? null : currentProject.getRootDir();
        if (com.larv.ide.infrastructure.projectconfig.ProjectConfigStore
            .isProtectedPath(root, targetDir)) {
            if (callback != null) {
                callback.onError("larv_config is managed by the configuration editor");
            }
            return;
        }
        executor.execute(() -> {
            try {
                if (source == null || !source.exists()) {
                    if (callback != null) callback.onError("Source not found");
                    return;
                }
                if (targetDir == null || !targetDir.exists() || !targetDir.isDirectory()) {
                    if (callback != null) callback.onError("Invalid target folder");
                    return;
                }
                if (source.getParentFile() != null
                    && source.getParentFile().getAbsolutePath().equals(targetDir.getAbsolutePath())) {
                    if (callback != null) callback.onSuccess(source);
                    return;
                }
                if (source.isDirectory() && targetDir.getAbsolutePath().startsWith(source.getAbsolutePath())) {
                    if (callback != null) callback.onError("Cannot move a folder into itself");
                    return;
                }
                File dest = new File(targetDir, source.getName());
                if (dest.exists()) {
                    if (callback != null) callback.onError("A file or folder with that name already exists in the target");
                    return;
                }
                if (source.renameTo(dest)) {
                    if (fileIO != null) {
                        fileIO.invalidate(source.getAbsolutePath());
                        fileIO.invalidate(dest.getAbsolutePath());
                    }
                    if (callback != null) callback.onSuccess(dest);
                } else {
                    if (callback != null) callback.onError("Failed to move");
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed to move file", e);
                if (callback != null) callback.onError("Failed to move: " + e.getMessage());
            }
        });
    }

    private static final int MAX_EDITOR_FILE_BYTES = 2 * 1024 * 1024;

    /**
     * Drops cached content for a file that changed outside the IDE (for
     * example when the Larv Agent edits it). Without this, the next read
     * returns the stale cached text and the agent's change is invisible.
     */
    public void invalidateFileCache(String path) {
        if (fileIO != null && path != null) fileIO.invalidate(path);
    }

    public void readFile(File file, OnFileReadCallback callback) {
        executor.execute(() -> {
            try {
                String content = fileIO.read(file);
                if (callback != null) callback.onContent(content);
            } catch (IOException e) {
                Log.e(TAG, "Failed to read file", e);
                if (callback != null) callback.onError("Failed to read: " + e.getMessage());
            }
        });
    }

    public void writeFile(File file, String content, OnFileOperationCallback callback) {
        executor.execute(() -> {
            try {
                // Keep the previous version before overwriting it.
                com.larv.ide.infrastructure.io.LocalHistory.recordQuietly(file);
                fileIO.write(file, content);
                if (callback != null) callback.onSuccess(file);
            } catch (IOException e) {
                Log.e(TAG, "Failed to write file", e);
                if (callback != null) callback.onError("Failed to write: " + e.getMessage());
            }
        });
    }

    public void refreshFileTree() {
        if (currentProject != null) {
            executor.execute(() -> {
                List<FileNode> rootNodes = buildFileTree(currentProject.getRootDir());
                if (listener != null) {
                    listener.onFileTreeUpdated(rootNodes);
                }
            });
        }
    }

    @NonNull
    private List<FileNode> buildFileTree(@NonNull File root) {
        List<FileNode> nodes = new ArrayList<>();
        File[] files = root.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.getName().startsWith(".")) {
                    nodes.add(buildNode(f, 0));
                }
            }
        }
        Collections.sort(nodes, (a, b) -> {
            if (a.getType() != b.getType()) {
                return a.getType() == FileNode.Type.DIRECTORY ? -1 : 1;
            }
            return a.getName().compareToIgnoreCase(b.getName());
        });
        return nodes;
    }

    @NonNull
    private FileNode buildNode(File file, int depth) {
        FileNode node = FileNode.fromFile(file, depth);
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!child.getName().startsWith(".")) {
                        node.addChild(buildNode(child, depth + 1));
                    }
                }
                node.sortChildren();
            }
        }
        return node;
    }

    private String sanitizeFileName(String name) {
        return name.replaceAll("[^a-zA-Z0-9_.-]", "_");
    }

    public interface OnProjectCreatedCallback {
        void onCreated(Project project);
        void onError(String error);
    }

    public interface OnFileOperationCallback {
        void onSuccess(File file);
        void onError(String error);
    }

    public interface OnFileReadCallback {
        void onContent(String content);
        void onError(String error);
    }
}
