package com.larv.ide.infrastructure.completion;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cheap, line-based symbol outline. It deliberately shares the indexer's
 * lightweight approach: no AST, no language server, no per-keystroke parsing.
 * A full pass is only made when the Structure view is visible or a symbol is
 * opened, and it is capped to keep work predictable on 2 GB devices.
 */
public final class SourceStructure {

    private static final int MAX_LINES = 1500;
    private static final int MAX_ITEMS = 300;

    private static final Pattern CLASS_PATTERN = Pattern.compile(
        "(?:public\\s+|private\\s+|protected\\s+|static\\s+|final\\s+|abstract\\s+)*"
            + "(?:class|interface|enum|record|@interface)\\s+(\\w+)");
    private static final Pattern METHOD_PATTERN = Pattern.compile(
        "(?:public\\s+|private\\s+|protected\\s+|static\\s+|final\\s+|abstract\\s+"
            + "|synchronized\\s+|native\\s+|strictfp\\s+)*"
            + "(?:<[^>]+>\\s+)?(\\w+(?:<[^>]+>)?)\\s+(\\w+)\\s*\\([^)]*\\)");
    private static final Pattern FIELD_PATTERN = Pattern.compile(
        "(?:public\\s+|private\\s+|protected\\s+|static\\s+|final\\s+|transient\\s+|volatile\\s+)*"
            + "(?:\\w+(?:<[^>]+>)?)\\s+(\\w+)\\s*[=;]");

    private SourceStructure() {}

    public static List<StructureItem> parse(String content) {
        List<StructureItem> out = new ArrayList<>();
        if (content == null || content.isEmpty()) return out;
        String[] lines = content.split("\\r?\\n");
        int max = Math.min(lines.length, MAX_LINES);
        for (int i = 0; i < max && out.size() < MAX_ITEMS; i++) {
            String line = lines[i];
            if (line.trim().isEmpty() || line.trim().startsWith("//")) continue;
            int lineNumber = i + 1;

            Matcher cls = CLASS_PATTERN.matcher(line);
            if (cls.find()) {
                out.add(new StructureItem(cls.group(1), classKind(line),
                    CompletionItem.Kind.CLASS, lineNumber, 0));
                continue;
            }
            Matcher method = METHOD_PATTERN.matcher(line);
            if (method.find()) {
                String name = method.group(2);
                if (!isControlWord(name)) {
                    out.add(new StructureItem(name,
                        method.group(1) + " " + name + "()",
                        CompletionItem.Kind.METHOD, lineNumber, 1));
                    continue;
                }
            }
            Matcher field = FIELD_PATTERN.matcher(line);
            if (field.find()) {
                String name = field.group(1);
                if (!isControlWord(name) && !"this".equals(name) && !"super".equals(name)) {
                    out.add(new StructureItem(name, "field",
                        CompletionItem.Kind.FIELD, lineNumber, 1));
                }
            }
        }
        return out;
    }

    /** Find a symbol's first definition-like occurrence (1-based line). */
    public static int findLine(String content, String symbolName) {
        if (content == null || symbolName == null || symbolName.isEmpty()) return -1;
        Pattern pattern = Pattern.compile("\\b" + Pattern.quote(symbolName) + "\\b");
        String[] lines = content.split("\\r?\\n");
        for (int i = 0; i < Math.min(lines.length, MAX_LINES); i++) {
            if (pattern.matcher(lines[i]).find()) return i + 1;
        }
        return -1;
    }

    private static String classKind(String line) {
        if (line.contains("interface")) return "interface";
        if (line.contains("enum")) return "enum";
        if (line.contains("record")) return "record";
        if (line.contains("@interface")) return "annotation";
        return "class";
    }

    private static boolean isControlWord(String name) {
        return "if".equals(name) || "for".equals(name) || "while".equals(name)
            || "switch".equals(name) || "catch".equals(name)
            || "synchronized".equals(name) || "return".equals(name)
            || "new".equals(name);
    }
}
