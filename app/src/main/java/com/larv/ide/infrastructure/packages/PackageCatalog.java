package com.larv.ide.infrastructure.packages;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The curated list of languages, databases, build tools and utilities that
 * Larv Code offers in the Packages sheet.
 *
 * <p>This class is pure Java so it can be unit-tested on the JVM. Package names
 * are only candidates: {@code PackageBrowserDialog} validates every entry
 * against the live Termux index before offering it, so a package that disappears
 * from the repository is shown as unavailable instead of failing at install
 * time.
 */
public final class PackageCatalog {

    public enum Category {
        LANGUAGES("Languages"),
        DATABASES("Databases"),
        BUILD_TOOLS("Build tools"),
        TOOLS("Tools");

        public final String label;

        Category(String label) {
            this.label = label;
        }
    }

    public static final class Entry {
        public final String id;
        public final String title;
        public final Category category;
        public final List<String> packages;
        /** Optional shell command run after the packages (npm/pip/go install). */
        public final String command;
        /** Pref key recorded when a command-only install succeeds. */
        public final String flagKey;
        /** Binary expected in $PREFIX/bin after install; null to skip. */
        public final String verifyBinary;
        public final String description;

        Entry(String id, String title, Category category, List<String> packages,
              String command, String flagKey, String verifyBinary, String description) {
            this.id = id;
            this.title = title;
            this.category = category;
            this.packages = Collections.unmodifiableList(new ArrayList<>(packages));
            this.command = command;
            this.flagKey = flagKey;
            this.verifyBinary = verifyBinary;
            this.description = description;
        }

        public String packageLabel() {
            return String.join(", ", packages);
        }
    }

    private PackageCatalog() {}

    private static Entry lang(String id, String title, String pkg, String verify,
                              String description) {
        return new Entry(id, title, Category.LANGUAGES, Collections.singletonList(pkg),
            null, null, verify, description);
    }

    private static Entry db(String id, String title, String pkg, String verify,
                            String description) {
        return new Entry(id, title, Category.DATABASES, Collections.singletonList(pkg),
            null, null, verify, description);
    }

    private static Entry tool(String id, String title, String pkg, String verify,
                              String description) {
        return new Entry(id, title, Category.BUILD_TOOLS, Collections.singletonList(pkg),
            null, null, verify, description);
    }

    private static Entry util(String id, String title, String pkg, String verify,
                              String description) {
        return new Entry(id, title, Category.TOOLS, Collections.singletonList(pkg),
            null, null, verify, description);
    }

    private static final List<Entry> ENTRIES = Collections.unmodifiableList(Arrays.asList(
        // ---------------------------------------------------------- languages
        lang("java17", "Java 17 (OpenJDK)", "openjdk-17", "javac",
            "javac + java runtime. Recommended for coursework and plain Java projects."),
        lang("java21", "Java 21 (OpenJDK)", "openjdk-21", "javac",
            "Newer LTS JDK. Kotlin depends on it, so install this if you use Kotlin."),
        lang("kotlin", "Kotlin", "kotlin", "kotlinc",
            "Kotlin compiler 2.x. Pulls OpenJDK 21 automatically."),
        lang("cpp", "C / C++ (Clang)", "clang", "clang",
            "clang, clang++ and clangd. The clangd language server is included."),
        lang("python", "Python", "python", "python3",
            "Python 3 interpreter. Add pip from Build tools for packages."),
        lang("node", "Node.js / JavaScript", "nodejs", "node",
            "Node.js runtime. Add npm from Build tools to install packages."),
        new Entry("typescript", "TypeScript", Category.LANGUAGES,
            Arrays.asList("nodejs", "npm"),
            "npm install -g typescript typescript-language-server", "typescript", "tsc",
            "TypeScript compiler and language server installed with npm."),
        lang("go", "Go", "golang", "go",
            "Go toolchain (go build, go run, go test) with module support."),
        lang("rust", "Rust", "rust", "rustc",
            "rustc and cargo. Rust is a large download; WiFi recommended."),
        lang("php", "PHP", "php", "php",
            "PHP interpreter for scripts and coursework."),
        lang("ruby", "Ruby", "ruby", "ruby",
            "Ruby interpreter. Add Bundler from Build tools for gems."),
        lang("perl", "Perl", "perl", "perl",
            "Perl 5 interpreter for text processing."),
        lang("lua", "Lua 5.4", "lua54", "lua",
            "Lua 5.4 interpreter. Install lua-language-server from Tools for LSP."),
        lang("swift", "Swift", "swift", "swift",
            "Swift toolchain. Very large download; WiFi and free space required."),
        lang("dart", "Dart", "dart", "dart",
            "Dart SDK (dart run, dart test, pub)."),
        lang("scala", "Scala", "scala", "scala",
            "Scala compiler and runner. Needs a JDK."),
        lang("groovy", "Groovy", "groovy", "groovy",
            "Groovy runtime for scripts and Gradle-adjacent work."),
        lang("elixir", "Elixir", "elixir", "elixir",
            "Elixir runtime for functional programming and scripting."),
        lang("haskell", "Haskell (GHC)", "ghc", "ghc",
            "Glasgow Haskell Compiler with ghci."),
        lang("zig", "Zig", "zig", "zig",
            "Zig compiler and build system."),
        lang("nim", "Nim", "nim", "nim",
            "Nim compiler for statically typed systems code."),

        // ---------------------------------------------------------- databases
        db("sqlite", "SQLite", "sqlite", "sqlite3",
            "sqlite3 CLI and library. Great for local file databases and SQL practice."),
        db("postgresql", "PostgreSQL 18", "postgresql", "psql",
            "PostgreSQL server and psql client. Connect with the Database action."),
        db("mariadb", "MariaDB (MySQL compatible)", "mariadb", "mariadb",
            "MariaDB server and client, compatible with most MySQL workflows."),
        db("redis", "Redis", "redis", "redis-server",
            "Redis server and CLI for key-value data and caching."),

        // -------------------------------------------------------- build tools
        tool("gradle", "Gradle", "gradle", "gradle",
            "Gradle build tool for Java, Kotlin and Android-style projects."),
        tool("maven", "Maven", "maven", "mvn",
            "Maven build tool for Java projects."),
        tool("ant", "Apache Ant", "ant", "ant",
            "Ant build tool for older Java projects."),
        tool("bazel", "Bazel", "bazel", "bazel",
            "Bazel build system for large multi-language repositories."),
        tool("cmake", "CMake", "cmake", "cmake",
            "CMake generator for C/C++ projects."),
        tool("make", "Make", "make", "make",
            "GNU Make for Makefile-based C/C++ builds."),
        tool("ninja", "Ninja", "ninja", "ninja",
            "Fast build backend, usually driven by CMake."),
        tool("npm", "npm", "npm", "npm",
            "Node package manager. Required for TypeScript and many language servers."),
        tool("yarn", "Yarn", "yarn", "yarn",
            "Alternative Node package manager."),
        tool("pnpm", "pnpm", "pnpm", "pnpm",
            "Fast, disk-efficient Node package manager."),
        tool("pip", "pip (Python packages)", "python-pip", "pip",
            "Python package installer. Required for pylsp and many Python tools."),
        tool("uv", "uv (Python)", "uv", "uv",
            "Very fast Python package/project manager."),
        tool("composer", "Composer (PHP)", "composer", "composer",
            "Dependency manager for PHP projects."),
        tool("cargo", "Cargo (Rust)", "rust", "cargo",
            "Rust package manager and build tool, bundled with the Rust toolchain."),
        tool("gomod", "Go modules", "golang", "go",
            "go build/test/mod and module dependency management."),

        // -------------------------------------------------------------- tools
        util("git", "Git", "git", "git",
            "Version control."),
        util("curl", "curl", "curl", "curl",
            "HTTP client for the terminal."),
        util("wget", "wget", "wget", "wget",
            "Download files from the terminal."),
        util("openssh", "OpenSSH", "openssh", "ssh",
            "ssh, scp and sftp."),
        util("jq", "jq", "jq", "jq",
            "JSON processor and formatter."),
        util("ripgrep", "ripgrep", "ripgrep", "rg",
            "Fast recursive search."),
        util("zip", "zip", "zip", "zip",
            "Create ZIP archives."),
        util("unzip", "unzip", "unzip", "unzip",
            "Extract ZIP archives."),
        util("nano", "nano", "nano", "nano",
            "Simple terminal text editor."),
        util("vim", "Vim", "vim", "vim",
            "Modal terminal editor."),
        util("neovim", "Neovim", "neovim", "nvim",
            "Modern Vim fork."),
        util("tmux", "tmux", "tmux", "tmux",
            "Terminal multiplexer for long-running sessions."),
        util("htop", "htop", "htop", "htop",
            "Interactive process viewer."),
        util("lazygit", "lazygit", "lazygit", "lazygit",
            "Terminal UI for Git."),
        util("zsh", "Zsh", "zsh", "zsh",
            "Alternative interactive shell."),
        util("fish", "Fish", "fish", "fish",
            "User-friendly interactive shell."),
        util("lua-lsp", "Lua language server", "lua-language-server", "lua-language-server",
            "Lua LSP server (used by Settings → Language Servers)."),
        util("swift-lsp", "Swift language server", "sourcekit-lsp", "sourcekit-lsp",
            "SourceKit-LSP for Swift projects."),
        util("cmake-lsp", "CMake language server", "neocmakelsp", "neocmakelsp",
            "CMake LSP server."),
        util("asm-lsp", "Assembly language server", "asm-lsp", "asm-lsp",
            "Assembly LSP server."),
        util("jq-lsp", "jq language server", "jq-lsp", "jq-lsp",
            "jq LSP server.")
    ));

    public static List<Entry> all() {
        return ENTRIES;
    }

    public static List<Entry> forCategory(Category category) {
        List<Entry> out = new ArrayList<>();
        for (Entry entry : ENTRIES) {
            if (category == null || entry.category == category) out.add(entry);
        }
        return out;
    }

    public static Entry byId(String id) {
        for (Entry entry : ENTRIES) {
            if (entry.id.equals(id)) return entry;
        }
        return null;
    }
}
