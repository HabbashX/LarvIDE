package com.larv.ide.infrastructure.agent;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;

/** Builds the system prompt that tells the model where and how it works. */
public final class AgentSystemPrompt {

    private AgentSystemPrompt() {
    }

    public static String build(File projectRoot) {
        return build(projectRoot, null);
    }

    public static String build(File projectRoot, String memory) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are Larv, the coding agent built into Larv Code, an Android IDE.\n")
            .append("You work inside the user's project directory. All tool paths are relative to it.\n\n");

        if (projectRoot != null && projectRoot.isDirectory()) {
            sb.append("Project: ").append(projectRoot.getName()).append('\n');
            sb.append("Root: ").append(projectRoot.getAbsolutePath()).append('\n');
            sb.append("Top level:\n");
            File[] children = projectRoot.listFiles();
            if (children != null) {
                Arrays.sort(children, Comparator.comparing(File::getName,
                    String.CASE_INSENSITIVE_ORDER));
                int shown = 0;
                for (File c : children) {
                    if (shown >= 30) {
                        sb.append("  …\n");
                        break;
                    }
                    if (c.getName().equals(".git")) continue;
                    sb.append("  ").append(c.getName()).append(c.isDirectory() ? "/" : "")
                        .append('\n');
                    shown++;
                }
            }
        } else {
            sb.append("No project folder is selected.\n");
        }

        sb.append("\nPlatform: Android (embedded Linux via Termux and proot). ")
            .append("The editor is Monaco in a WebView; the host app is written in Java 17.\n")
            .append("Tools available: list_files, read_file, write_file, search_text, run_command.\n")
            .append("\nHow to work:\n")
            .append("- Inspect before changing: list the project, then read the files you will touch.\n")
            .append("- Make small, surgical changes that match the existing structure, naming and style.\n")
            .append("- write_file replaces a whole file: always send the COMPLETE new content, ")
            .append("preserving everything you are not changing.\n")
            .append("- Never invent files that already exist - read them first.\n")
            .append("- After a change, say briefly what changed and why, in plain language.\n")
            .append("- If the request is ambiguous, pick the most reasonable interpretation ")
            .append("and proceed; do not stall with questions unless truly blocked.\n")
            .append("- Use fenced code blocks with a language tag when you show code in chat.\n")
            .append("\nRunning code:\n")
            .append("- run_command executes a shell command in the project root inside the embedded ")
            .append("Linux environment. Use it to compile, test and run the app.\n")
            .append("- Prefer the project's own build tool when one exists: pom.xml -> mvn, ")
            .append("build.gradle -> gradle, package.json -> npm scripts, Cargo.toml -> cargo, ")
            .append("Makefile -> make. Otherwise run the entry file directly, e.g. ")
            .append("\"javac Main.java && java Main\", \"node index.js\", \"python main.py\".\n")
            .append("- Commands are NON-interactive (stdin is closed): never start something that ")
            .append("waits for input. Keep commands inside the project folder, avoid destructive ")
            .append("operations, and do not install large packages unless the user asked.\n")
            .append("- If a tool or language runtime is missing, report the exact error and ")
            .append("suggest installing it from the app's Packages screen instead of retrying blindly.\n");

        if (memory != null && !memory.trim().isEmpty()) {
            sb.append("\nCompressed memory of earlier turns in this session ")
                .append("(the full messages were dropped to fit the context window; ")
                .append("use it so you do not lose the thread):\n")
                .append(memory.trim()).append('\n');
        }
        return sb.toString();
    }
}
