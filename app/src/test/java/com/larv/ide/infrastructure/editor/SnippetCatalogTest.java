package com.larv.ide.infrastructure.editor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class SnippetCatalogTest {

    @Test
    public void javaHasTheCoreTemplates() {
        List<SnippetCatalog.Snippet> snippets = SnippetCatalog.forLanguage("java");
        Set<String> triggers = new HashSet<>();
        for (SnippetCatalog.Snippet snippet : snippets) triggers.add(snippet.trigger);
        assertTrue(triggers.contains("sout"));
        assertTrue(triggers.contains("psvm"));
        assertTrue(triggers.contains("fori"));
    }

    @Test
    public void everySnippetIsWellFormed() {
        Set<String> keys = new HashSet<>();
        for (SnippetCatalog.Snippet snippet : SnippetCatalog.all()) {
            assertTrue("duplicate " + snippet.language + "/" + snippet.trigger,
                keys.add(snippet.language + "/" + snippet.trigger));
            assertFalse(snippet.trigger.trim().isEmpty());
            assertFalse(snippet.body.trim().isEmpty());
            assertFalse(snippet.description.trim().isEmpty());
            assertTrue("body should carry a tab stop: " + snippet.trigger,
                snippet.body.contains("${"));
        }
    }

    @Test
    public void unknownLanguageIsEmpty() {
        assertTrue(SnippetCatalog.forLanguage("klingon").isEmpty());
        assertTrue(SnippetCatalog.forLanguage(null).isEmpty());
    }

    @Test
    public void languageLookupIsCaseInsensitive() {
        assertFalse(SnippetCatalog.forLanguage("JAVA").isEmpty());
    }
}
