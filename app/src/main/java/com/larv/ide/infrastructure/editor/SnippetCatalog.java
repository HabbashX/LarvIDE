package com.larv.ide.infrastructure.editor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Live templates per language, expanded by the Monaco completion popup with
 * real snippet tab stops. Pure Java so the catalog is unit-testable.
 */
public final class SnippetCatalog {

    /** One template: what you type, what it means, what it expands to. */
    public static final class Snippet {
        public final String language;
        public final String trigger;
        public final String description;
        public final String body;

        public Snippet(String language, String trigger, String description, String body) {
            this.language = language;
            this.trigger = trigger;
            this.description = description;
            this.body = body;
        }
    }

    private static final Map<String, List<Snippet>> BY_LANGUAGE;

    static {
        Map<String, List<Snippet>> map = new LinkedHashMap<>();

        List<Snippet> java = new ArrayList<>();
        java.add(new Snippet("java", "sout", "Print to standard output",
            "System.out.println(${1});"));
        java.add(new Snippet("java", "psvm", "Main method",
            "public static void main(String[] args) {\n\t${1}\n}"));
        java.add(new Snippet("java", "fori", "Indexed for loop",
            "for (int ${1:i} = 0; ${1:i} < ${2:limit}; ${1:i}++) {\n\t${3}\n}"));
        java.add(new Snippet("java", "foreach", "Enhanced for loop",
            "for (${1:String} ${2:item} : ${3:items}) {\n\t${4}\n}"));
        java.add(new Snippet("java", "tryc", "Try / catch",
            "try {\n\t${1}\n} catch (${2:Exception} e) {\n\t${3:e.printStackTrace();}\n}"));
        java.add(new Snippet("java", "ifelse", "If / else",
            "if (${1:condition}) {\n\t${2}\n} else {\n\t${3}\n}"));
        map.put("java", java);

        List<Snippet> c = new ArrayList<>();
        c.add(new Snippet("c", "main", "main function",
            "int main(int argc, char **argv) {\n\t${1}\n\treturn 0;\n}"));
        c.add(new Snippet("c", "fori", "Indexed for loop",
            "for (int ${1:i} = 0; ${1:i} < ${2:n}; ${1:i}++) {\n\t${3}\n}"));
        c.add(new Snippet("c", "printf", "Formatted print",
            "printf(\"${1:%d}\\\\n\", ${2:value});"));
        map.put("c", c);
        // Same templates, but tagged for C++ so the catalog has no duplicates.
        List<Snippet> cpp = new ArrayList<>();
        for (Snippet snippet : c) {
            cpp.add(new Snippet("cpp", snippet.trigger, snippet.description, snippet.body));
        }
        map.put("cpp", cpp);

        List<Snippet> python = new ArrayList<>();
        python.add(new Snippet("python", "def", "Function",
            "def ${1:name}(${2}):\n\t${3:pass}"));
        python.add(new Snippet("python", "class", "Class",
            "class ${1:Name}:\n\tdef __init__(self${2}):\n\t\t${3:pass}"));
        python.add(new Snippet("python", "ifmain", "Script entry point",
            "if __name__ == \"__main__\":\n\t${1:main()}"));
        python.add(new Snippet("python", "forin", "For loop",
            "for ${1:item} in ${2:items}:\n\t${3:pass}"));
        map.put("python", python);

        List<Snippet> js = new ArrayList<>();
        js.add(new Snippet("javascript", "fn", "Function",
            "function ${1:name}(${2}) {\n\t${3}\n}"));
        js.add(new Snippet("javascript", "log", "Console log", "console.log(${1});"));
        js.add(new Snippet("javascript", "if", "If statement",
            "if (${1:condition}) {\n\t${2}\n}"));
        js.add(new Snippet("javascript", "forof", "For of loop",
            "for (const ${1:item} of ${2:items}) {\n\t${3}\n}"));
        map.put("javascript", js);
        List<Snippet> ts = new ArrayList<>();
        for (Snippet snippet : js) {
            ts.add(new Snippet("typescript", snippet.trigger, snippet.description,
                snippet.body));
        }
        map.put("typescript", ts);

        List<Snippet> shell = new ArrayList<>();
        shell.add(new Snippet("shell", "if", "If statement",
            "if [ ${1:condition} ]; then\n\t${2}\nfi"));
        shell.add(new Snippet("shell", "for", "For loop",
            "for ${1:item} in ${2:list}; do\n\t${3}\n done"));
        shell.add(new Snippet("shell", "func", "Function",
            "${1:name}() {\n\t${2}\n}"));
        map.put("shell", shell);

        List<Snippet> go = new ArrayList<>();
        go.add(new Snippet("go", "main", "main function",
            "func main() {\n\t${1}\n}"));
        go.add(new Snippet("go", "fori", "Indexed for loop",
            "for i := 0; i < ${1:n}; i++ {\n\t${2}\n}"));
        go.add(new Snippet("go", "iferr", "Error check",
            "if err != nil {\n\t${1:return err}\n}"));
        map.put("go", go);

        List<Snippet> kotlin = new ArrayList<>();
        kotlin.add(new Snippet("kotlin", "fun", "Function",
            "fun ${1:name}(${2}) {\n\t${3}\n}"));
        kotlin.add(new Snippet("kotlin", "main", "main function",
            "fun main() {\n\t${1}\n}"));
        map.put("kotlin", kotlin);

        BY_LANGUAGE = Collections.unmodifiableMap(map);
    }

    private SnippetCatalog() {
    }

    public static List<Snippet> forLanguage(String language) {
        if (language == null) return Collections.emptyList();
        List<Snippet> snippets = BY_LANGUAGE.get(language.toLowerCase(java.util.Locale.ROOT));
        return snippets == null ? Collections.emptyList() : snippets;
    }

    /** Every template, so the editor can register one provider for all of them. */
    public static List<Snippet> all() {
        List<Snippet> out = new ArrayList<>();
        for (List<Snippet> snippets : BY_LANGUAGE.values()) out.addAll(snippets);
        return out;
    }
}
