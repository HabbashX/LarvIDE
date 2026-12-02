package com.larv.ide.infrastructure.completion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class SourceStructureTest {

    @Test
    public void parsesClassesMethodsAndFields() {
        String source = "public class Demo {\n"
            + "    private int count = 0;\n"
            + "    public void run() {\n"
            + "    }\n"
            + "    static String name() { return \"\"; }\n"
            + "}\n";
        List<StructureItem> items = SourceStructure.parse(source);
        assertTrue(has(items, "Demo", CompletionItem.Kind.CLASS));
        assertTrue(has(items, "count", CompletionItem.Kind.FIELD));
        assertTrue(has(items, "run", CompletionItem.Kind.METHOD));
        assertTrue(has(items, "name", CompletionItem.Kind.METHOD));
    }

    @Test
    public void controlFlowIsNotTreatedAsMethod() {
        String source = "class A {\n  void m() {\n    if (x) {}\n    for (;;) {}\n  }\n}\n";
        List<StructureItem> items = SourceStructure.parse(source);
        assertFalse(hasName(items, "if"));
        assertFalse(hasName(items, "for"));
    }

    @Test
    public void findLineReturnsFirstDefinition() {
        String source = "class A {\n  int value;\n  void value() {}\n}\n";
        assertEquals(2, SourceStructure.findLine(source, "value"));
        assertEquals(-1, SourceStructure.findLine(source, "missing"));
    }

    @Test
    public void emptySourceProducesNothing() {
        assertTrue(SourceStructure.parse("").isEmpty());
        assertTrue(SourceStructure.parse(null).isEmpty());
    }

    private static boolean has(List<StructureItem> items, String name,
                               CompletionItem.Kind kind) {
        for (StructureItem item : items) {
            if (item.name.equals(name) && item.kind == kind) return true;
        }
        return false;
    }

    private static boolean hasName(List<StructureItem> items, String name) {
        for (StructureItem item : items) {
            if (item.name.equals(name)) return true;
        }
        return false;
    }
}
