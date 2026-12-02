package com.larv.ide.infrastructure.completion;

/** One navigable symbol in the Structure view. */
public final class StructureItem {
    public final String name;
    public final String detail;
    public final CompletionItem.Kind kind;
    public final int line;
    public final int depth;

    public StructureItem(String name, String detail, CompletionItem.Kind kind,
                         int line, int depth) {
        this.name = name;
        this.detail = detail;
        this.kind = kind;
        this.line = line;
        this.depth = depth;
    }
}
