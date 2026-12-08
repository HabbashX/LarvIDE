package com.larv.ide.infrastructure.buildtools;

import java.io.File;
import java.util.Arrays;
import java.util.List;

/**
 * Builds the command used by the opt-in "Run with the project build tool"
 * setting. Pure Java so every mapping is unit-testable.
 *
 * <p>The command is executed by {@code bash -c} in the embedded Linux prefix,
 * with the project root as the working directory. No tool is bundled: the
 * binary must already be installed in Termux.</p>
 */
public final class BuildToolRunCommand {

    /** Settings key. Off by default - plain javac/direct run stays the default. */
    public static final String PREF_USE_BUILD_TOOL_FOR_RUN =
        "useBuildToolForRun";

    private BuildToolRunCommand() {
    }

    /**
     * The run command for a detected tool, or {@code null} when that tool has
     * no conventional run task (the caller then falls back to a direct run).
     */
    public static List<String> forTool(File root, String tool) {
        if (root == null || tool == null) return null;
        String shell;
        switch (tool) {
            case "gradle":
                shell = new File(root, "gradlew").isFile()
                    ? "sh gradlew run" : "gradle run";
                break;
            case "maven":
                shell = (new File(root, "mvnw").isFile() ? "sh mvnw" : "mvn")
                    + " compile exec:java";
                break;
            case "npm":
            case "package_json":
                shell = "npm start";
                break;
            case "cargo":
                shell = "cargo run";
                break;
            case "go":
                shell = "go run .";
                break;
            case "uv":
                shell = "uv run";
                break;
            case "make":
                List<String> targets = BuildTaskProvider.makeTargets(
                    new File(root, "Makefile"));
                shell = targets.contains("run") ? "make run" : "make";
                break;
            case "cmake":
                shell = "cmake --build build";
                break;
            case "composer":
                shell = "composer start";
                break;
            default:
                return null;
        }
        return Arrays.asList("bash", "-c", shell);
    }
}
