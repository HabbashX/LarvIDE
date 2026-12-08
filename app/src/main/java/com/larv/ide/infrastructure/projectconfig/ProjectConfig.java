package com.larv.ide.infrastructure.projectconfig;

import com.habbashx.larvey.annotations.LarveyConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * The project configuration stored in {@code larv_config/config.larvey}.
 *
 * <p>Mapped by Larvey: the root block is {@code project}. Every field has a
 * safe default so a partial file still produces a usable config. The file is
 * managed by the configuration editor; the agent may only change values of
 * these existing fields, never add new ones.</p>
 */
@LarveyConfig("project")
public final class ProjectConfig {

    public String name = "";
    public String author = "";
    /** Language id, e.g. "java", "python", "cpp". Drives the default server. */
    public String language = "";

    public Build build = new Build();
    public Lsp lsp = new Lsp();
    public Run run = new Run();

    /** Language ids accepted by the editor and the agent tool. */
    public static final java.util.Set<String> KNOWN_LANGUAGES =
        new java.util.LinkedHashSet<>(java.util.Arrays.asList(
            "", "java", "kotlin", "python", "javascript", "typescript", "cpp", "c",
            "html", "css", "sql", "go", "rust", "php", "ruby", "lua", "shell",
            "swift", "dart"));

    public static final java.util.Set<String> KNOWN_BUILD_TOOLS =
        new java.util.LinkedHashSet<>(java.util.Arrays.asList(
            "none", "gradle", "maven", "make", "cmake", "npm", "cargo"));

    public static final class Build {
        /** gradle, maven, make, cmake, npm, cargo or none. */
        public String tool = "none";
        public String entry = "";
    }

    public static final class Lsp {
        /** Allowed language server ids (see LspProvider). Empty means none. */
        public List<String> servers = new ArrayList<>();
        /** Hard cap of concurrently running servers for this project. */
        public int maxServers = 1;
        /** Device-wide fallback cap when the project has no valid value. */
        public int defaultMaxServers = 1;
    }

    public static final class Run {
        public List<String> args = new ArrayList<>();
        /** Termux packages this project expects in the Linux environment. */
        public List<String> packages = new ArrayList<>();
    }

    /**
     * Repairs a document that was partially mapped: nulls become empty values
     * and the server limits are clamped to 1..4.
     */
    public ProjectConfig sanitized() {
        if (name == null) name = "";
        if (author == null) author = "";
        if (language == null) language = "";
        if (build == null) build = new Build();
        if (build.tool == null || build.tool.trim().isEmpty()) build.tool = "none";
        if (build.entry == null) build.entry = "";
        if (lsp == null) lsp = new Lsp();
        if (lsp.servers == null) lsp.servers = new ArrayList<>();
        lsp.servers.removeIf(s -> s == null || s.trim().isEmpty());
        lsp.maxServers = clampCap(lsp.maxServers, 1);
        lsp.defaultMaxServers = clampCap(lsp.defaultMaxServers, 1);
        if (run == null) run = new Run();
        if (run.args == null) run.args = new ArrayList<>();
        if (run.packages == null) run.packages = new ArrayList<>();
        run.packages.removeIf(p -> p == null || p.trim().isEmpty());
        return this;
    }

    private static int clampCap(int value, int fallback) {
        if (value <= 0) return fallback;
        return Math.max(1, Math.min(4, value));
    }

    /** The effective concurrency cap: project value, else the device default. */
    public int effectiveMaxServers() {
        if (lsp == null) return 1;
        if (lsp.maxServers > 0) return clampCap(lsp.maxServers, 1);
        return clampCap(lsp.defaultMaxServers, 1);
    }

    public boolean allowsServer(String id) {
        return id != null && lsp != null && lsp.servers.contains(id);
    }
}
