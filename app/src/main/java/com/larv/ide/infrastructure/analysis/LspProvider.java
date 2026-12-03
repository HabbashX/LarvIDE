package com.larv.ide.infrastructure.analysis;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The language-server matrix: which server command serves which language id,
 * where it comes from, and whether it is heavy enough to warn about.
 *
 * <p>Pure Java so the mapping can be unit-tested. A server is only ever started
 * after the user enables it in Settings; installing a package never enables
 * anything.</p>
 */
public final class LspProvider {

    public final String id;
    /** LSP languageId sent in textDocument/didOpen. */
    public final String languageId;
    public final String title;
    public final String command;
    /** Honest install hint shown in Settings. */
    public final String installHint;
    /** True for servers that can use hundreds of MB (warn before enabling). */
    public final boolean heavy;

    public LspProvider(String id, String languageId, String title, String command,
                       String installHint, boolean heavy) {
        this.id = id;
        this.languageId = languageId;
        this.title = title;
        this.command = command;
        this.installHint = installHint;
        this.heavy = heavy;
    }

    private static final List<LspProvider> ALL;

    static {
        List<LspProvider> list = new ArrayList<>();
        list.add(new LspProvider("java", "java", "Java", "jdtls",
            "Eclipse JDT Language Server — manual install (not packaged by Termux)", true));
        list.add(new LspProvider("python", "python", "Python", "pylsp",
            "python-lsp-server — Packages → pip", false));
        list.add(new LspProvider("cpp", "cpp", "C/C++", "clangd",
            "clang — bundles clangd (Packages → Languages)", false));
        list.add(new LspProvider("typescript", "typescript", "TypeScript / JavaScript",
            "typescript-language-server --stdio",
            "typescript-language-server — Packages → npm (npm install -g typescript-language-server)", false));
        list.add(new LspProvider("go", "go", "Go", "gopls",
            "gopls — run: go install golang.org/x/tools/gopls@latest", false));
        list.add(new LspProvider("rust", "rust", "Rust", "rust-analyzer",
            "rust-analyzer — manual install (large)", true));
        list.add(new LspProvider("php", "php", "PHP", "intelephense --stdio",
            "intelephense — run: npm install -g intelephense", false));
        list.add(new LspProvider("ruby", "ruby", "Ruby", "solargraph stdio",
            "solargraph — run: gem install solargraph", false));
        list.add(new LspProvider("lua", "lua", "Lua", "lua-language-server",
            "lua-language-server — Packages → Tools", false));
        list.add(new LspProvider("bash", "shellscript", "Bash / Shell",
            "bash-language-server start",
            "bash-language-server — run: npm install -g bash-language-server", false));
        list.add(new LspProvider("json", "json", "JSON",
            "vscode-json-language-server --stdio",
            "vscode-langservers-extracted — run: npm install -g vscode-langservers-extracted",
            false));
        list.add(new LspProvider("html", "html", "HTML",
            "vscode-html-language-server --stdio",
            "vscode-langservers-extracted — run: npm install -g vscode-langservers-extracted",
            false));
        list.add(new LspProvider("css", "css", "CSS",
            "vscode-css-language-server --stdio",
            "vscode-langservers-extracted — run: npm install -g vscode-langservers-extracted",
            false));
        list.add(new LspProvider("yaml", "yaml", "YAML",
            "yaml-language-server --stdio",
            "yaml-language-server — run: npm install -g yaml-language-server", false));
        list.add(new LspProvider("sql", "sql", "SQL",
            "sql-language-server up --method stdio",
            "sql-language-server — npm (when available; SQL files still run via psql/sqlite3)",
            false));
        list.add(new LspProvider("swift", "swift", "Swift", "sourcekit-lsp",
            "sourcekit-lsp — Packages → Tools", true));
        list.add(new LspProvider("cmake", "cmake", "CMake", "neocmakelsp --stdio",
            "neocmakelsp — Packages → Tools", false));
        list.add(new LspProvider("asm", "asm", "Assembly", "asm-lsp",
            "asm-lsp — Packages → Tools", false));
        ALL = Collections.unmodifiableList(list);
    }

    public static List<LspProvider> all() {
        return ALL;
    }

    public static LspProvider byId(String id) {
        if (id == null) return null;
        for (LspProvider provider : ALL) {
            if (provider.id.equals(id)) return provider;
        }
        return null;
    }

    public static String languageIdFor(String id) {
        LspProvider provider = byId(id);
        return provider != null ? provider.languageId : (id == null ? "plaintext" : id);
    }

    /** Map a file name to the provider id, or null when no server applies. */
    public static String idForFile(String fileName) {
        if (fileName == null) return null;
        String f = fileName.toLowerCase(java.util.Locale.ROOT);
        if (f.endsWith(".java")) return "java";
        if (f.endsWith(".py")) return "python";
        if (f.endsWith(".c") || f.endsWith(".cc") || f.endsWith(".cpp")
            || f.endsWith(".cxx") || f.endsWith(".h") || f.endsWith(".hpp")) return "cpp";
        if (f.endsWith(".js") || f.endsWith(".jsx") || f.endsWith(".ts")
            || f.endsWith(".tsx") || f.endsWith(".mjs") || f.endsWith(".cjs")) {
            return "typescript";
        }
        if (f.endsWith(".go")) return "go";
        if (f.endsWith(".rs")) return "rust";
        if (f.endsWith(".php")) return "php";
        if (f.endsWith(".rb")) return "ruby";
        if (f.endsWith(".lua")) return "lua";
        if (f.endsWith(".sh") || f.endsWith(".bash")) return "bash";
        if (f.endsWith(".json")) return "json";
        if (f.endsWith(".html") || f.endsWith(".htm")) return "html";
        if (f.endsWith(".css")) return "css";
        if (f.endsWith(".yaml") || f.endsWith(".yml")) return "yaml";
        if (f.endsWith(".sql")) return "sql";
        if (f.endsWith(".swift")) return "swift";
        if (f.endsWith(".cmake") || f.equalsIgnoreCase("CMakeLists.txt")) return "cmake";
        if (f.endsWith(".s") || f.endsWith(".asm")) return "asm";
        return null;
    }
}
