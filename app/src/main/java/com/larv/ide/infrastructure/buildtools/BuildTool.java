package com.larv.ide.infrastructure.buildtools;

import android.content.SharedPreferences;

import com.larv.ide.infrastructure.setup.SetupConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A build toolchain offered when creating a project: plain compilers (javac,
 * clang, python...) and project scaffolding tools (Gradle, Maven, CMake...).
 *
 * <p>Package lives under {@code buildtools}, not {@code build}: the latter is
 * ignored by Git's build/ pattern and the class was once lost that way.</p>
 */
public final class BuildTool {

    /** What kind of build file a tool scaffolds, for the project creator. */
    public enum Kind {
        NONE, GRADLE, MAVEN, CMAKE, MAKE, PACKAGE_JSON, CARGO, GO_MOD, COMPOSER, UV,
        PUBSPEC, SWIFT_PACKAGE, ZIG
    }

    public final String id;
    public final String title;
    public final String description;
    public final List<String> packages;
    public final String command;
    public final String flagKey;
    public final String verifyBinary;
    public final String buildFileName;
    public final Kind kind;
    public final List<SetupConfig.Language> languages;

    private static final List<BuildTool> ALL;

    private BuildTool(String id, String title, String description, List<String> packages,
                      String command, String flagKey, String verifyBinary,
                      String buildFileName, Kind kind,
                      List<SetupConfig.Language> languages) {
        this.id = id;
        this.title = title;
        this.description = description;
        this.packages = Collections.unmodifiableList(new ArrayList<>(packages));
        this.command = command;
        this.flagKey = flagKey;
        this.verifyBinary = verifyBinary;
        this.buildFileName = buildFileName;
        this.kind = kind;
        this.languages = Collections.unmodifiableList(new ArrayList<>(languages));
    }

    public boolean supports(SetupConfig.Language language) {
        return language != null && languages.contains(language);
    }

    public boolean isInstalled(SharedPreferences prefs) {
        if (prefs == null) return false;
        if (flagKey != null && prefs.getBoolean(SetupConfig.installFlag(flagKey), false)) {
            return true;
        }
        if (packages.isEmpty()) return false;
        for (String pkg : packages) {
            if (!prefs.getBoolean(SetupConfig.toolchainFlag(pkg), false)) return false;
        }
        return true;
    }

    public String installLabel() {
        if (packages.isEmpty()) return title;
        return "Install " + String.join(", ", packages);
    }

    private static BuildTool plain(String id, String title, String description,
                                   String pkg, String binary,
                                   SetupConfig.Language... languages) {
        return new BuildTool(id, title, description, Collections.singletonList(pkg),
            null, null, binary, null, Kind.NONE, Arrays.asList(languages));
    }

    private static BuildTool tool(String id, String title, String buildFileName, Kind kind,
                                  List<String> packages, String binary,
                                  SetupConfig.Language... languages) {
        // Scaffolding tools need no post-install command; the binary is used to
        // verify the install instead. Only withCommand() sets a real command.
        return new BuildTool(id, title, "Scaffolds " + buildFileName, packages,
            null, null, binary, buildFileName, kind, Arrays.asList(languages));
    }

    private BuildTool withCommand(String command, String flagKey, String verifyBinary) {
        return new BuildTool(id, title, description, packages, command, flagKey,
            verifyBinary, buildFileName, kind, languages);
    }

    public static List<BuildTool> all() {
        return ALL;
    }

    public static List<BuildTool> forLanguage(SetupConfig.Language language) {
        List<BuildTool> result = new ArrayList<>();
        if (language == null) return result;
        for (BuildTool tool : ALL) {
            if (tool.supports(language)) result.add(tool);
        }
        return result;
    }

    public static BuildTool byId(String id) {
        if (id == null) return null;
        for (BuildTool tool : ALL) {
            if (tool.id.equals(id)) return tool;
        }
        return null;
    }

    public static BuildTool defaultFor(SetupConfig.Language language) {
        List<BuildTool> tools = forLanguage(language);
        return tools.isEmpty() ? null : tools.get(0);
    }

    static {
        List<BuildTool> tools = new ArrayList<>();
        tools.add(plain("javac", "Plain javac", "Compile single files with javac",
            "openjdk-17", "javac", SetupConfig.Language.JAVA));
        tools.add(tool("gradle", "Gradle", "build.gradle", Kind.GRADLE,
            Arrays.asList("gradle"), "gradle",
            SetupConfig.Language.JAVA, SetupConfig.Language.KOTLIN));
        tools.add(tool("maven", "Maven", "pom.xml", Kind.MAVEN,
            Arrays.asList("maven"), "mvn", SetupConfig.Language.JAVA));
        tools.add(plain("kotlinc", "Kotlin compiler", "Compile with kotlinc",
            "kotlin", "kotlinc", SetupConfig.Language.KOTLIN));
        tools.add(plain("clang", "Plain clang", "Compile C/C++ with clang++",
            "clang", "clang", SetupConfig.Language.CPP));
        tools.add(tool("cmake", "CMake", "CMakeLists.txt", Kind.CMAKE,
            Arrays.asList("cmake"), "cmake", SetupConfig.Language.CPP));
        tools.add(tool("make", "Make", "Makefile", Kind.MAKE,
            Arrays.asList("make"), "make", SetupConfig.Language.CPP));
        tools.add(plain("python", "Plain Python", "Run scripts with python3",
            "python", "python3", SetupConfig.Language.PYTHON));
        tools.add(tool("uv", "uv", "pyproject.toml", Kind.UV,
            Arrays.asList("uv"), "uv", SetupConfig.Language.PYTHON));
        tools.add(tool("npm", "npm", "package.json", Kind.PACKAGE_JSON,
            Arrays.asList("npm"), "npm",
            SetupConfig.Language.NODE, SetupConfig.Language.TYPESCRIPT));
        tools.add(tool("tsc", "TypeScript compiler", "package.json + tsconfig.json",
            Kind.PACKAGE_JSON, Arrays.asList("npm"), "npm",
            SetupConfig.Language.TYPESCRIPT)
            .withCommand("npm install -g typescript", "typescript", "tsc"));
        tools.add(tool("go", "Go modules", "go.mod", Kind.GO_MOD,
            Arrays.asList("golang"), "go", SetupConfig.Language.GO));
        tools.add(tool("cargo", "Cargo", "Cargo.toml", Kind.CARGO,
            Arrays.asList("rust"), "cargo", SetupConfig.Language.RUST));
        tools.add(tool("composer", "Composer", "composer.json", Kind.COMPOSER,
            Arrays.asList("composer"), "composer", SetupConfig.Language.PHP));
        tools.add(plain("ruby", "Ruby", "Run with ruby",
            "ruby", "ruby", SetupConfig.Language.RUBY));
        tools.add(plain("perl", "Perl", "Run with perl",
            "perl", "perl", SetupConfig.Language.PERL));
        tools.add(plain("lua", "Lua 5.4", "Run with lua",
            "lua54", "lua", SetupConfig.Language.LUA));
        tools.add(tool("swift", "Swift Package", "Package.swift", Kind.SWIFT_PACKAGE,
            Arrays.asList("swift"), "swift", SetupConfig.Language.SWIFT));
        tools.add(tool("dart", "Dart / pub", "pubspec.yaml", Kind.PUBSPEC,
            Arrays.asList("dart"), "dart", SetupConfig.Language.DART));
        tools.add(plain("scala", "Scala", "Run with scala",
            "scala", "scala", SetupConfig.Language.SCALA));
        tools.add(plain("groovy", "Groovy", "Run with groovy",
            "groovy", "groovy", SetupConfig.Language.GROOVY));
        tools.add(plain("elixir", "Elixir", "Run with elixir",
            "elixir", "elixir", SetupConfig.Language.ELIXIR));
        tools.add(plain("ghc", "GHC", "Compile with ghc",
            "ghc", "ghc", SetupConfig.Language.HASKELL));
        tools.add(tool("zig", "Zig build", "build.zig", Kind.ZIG,
            Arrays.asList("zig"), "zig", SetupConfig.Language.ZIG));
        tools.add(plain("nim", "Nim", "Compile with nim",
            "nim", "nim", SetupConfig.Language.NIM));
        tools.add(plain("sqlite", "SQLite client", "Run against a local SQLite file",
            "sqlite", "sqlite3", SetupConfig.Language.SQL));
        tools.add(plain("psql", "PostgreSQL client", "Run against a PostgreSQL server",
            "postgresql", "psql", SetupConfig.Language.SQL));
        ALL = Collections.unmodifiableList(tools);
    }
}
