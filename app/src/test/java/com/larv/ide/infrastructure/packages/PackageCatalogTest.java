package com.larv.ide.infrastructure.packages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class PackageCatalogTest {

    @Test
    public void everyEntryHasUsableMetadata() {
        List<PackageCatalog.Entry> entries = PackageCatalog.all();
        assertFalse(entries.isEmpty());
        Set<String> ids = new HashSet<>();
        for (PackageCatalog.Entry entry : entries) {
            assertTrue("blank id", entry.id != null && !entry.id.trim().isEmpty());
            assertTrue("duplicate id: " + entry.id, ids.add(entry.id));
            assertNotNull(entry.title);
            assertNotNull(entry.category);
            assertFalse("no packages for " + entry.id, entry.packages.isEmpty());
            for (String pkg : entry.packages) {
                assertFalse("blank package in " + entry.id,
                    pkg == null || pkg.trim().isEmpty());
            }
            assertFalse("no description for " + entry.id,
                entry.description == null || entry.description.trim().isEmpty());
        }
    }

    @Test
    public void catalogCoversLanguagesDatabasesAndBuildTools() {
        assertNotNull(PackageCatalog.byId("python"));
        assertNotNull(PackageCatalog.byId("kotlin"));
        assertNotNull(PackageCatalog.byId("typescript"));
        assertNotNull(PackageCatalog.byId("sqlite"));
        assertNotNull(PackageCatalog.byId("postgresql"));
        assertNotNull(PackageCatalog.byId("gradle"));
        assertNotNull(PackageCatalog.byId("maven"));
        assertNotNull(PackageCatalog.byId("cmake"));
    }

    @Test
    public void categoryFilterOnlyReturnsThatCategory() {
        for (PackageCatalog.Category category : PackageCatalog.Category.values()) {
            List<PackageCatalog.Entry> entries = PackageCatalog.forCategory(category);
            assertFalse("empty category " + category, entries.isEmpty());
            for (PackageCatalog.Entry entry : entries) {
                assertEquals(category, entry.category);
            }
        }
    }

    @Test
    public void nullCategoryReturnsEverything() {
        assertEquals(PackageCatalog.all().size(),
            PackageCatalog.forCategory(null).size());
    }

    @Test
    public void languageServersAreOfferedInTheirOwnCategory() {
        List<PackageCatalog.Entry> servers =
            PackageCatalog.forCategory(PackageCatalog.Category.LSP);
        assertFalse(servers.isEmpty());
        for (String id : new String[]{"java-lsp", "python-lsp", "typescript-lsp",
            "bash-lsp", "web-lsp", "yaml-lsp", "php-lsp", "ruby-lsp", "go-lsp",
            "rust-lsp", "sql-lsp", "lua-lsp", "cmake-lsp", "asm-lsp"}) {
            PackageCatalog.Entry entry = PackageCatalog.byId(id);
            assertNotNull("missing language server " + id, entry);
            assertEquals(PackageCatalog.Category.LSP, entry.category);
            assertNotNull("no binary to verify for " + id, entry.verifyBinary);
        }
    }

    @Test
    public void commandOnlyServersRecordAnInstallFlag() {
        for (PackageCatalog.Entry entry : PackageCatalog.forCategory(
            PackageCatalog.Category.LSP)) {
            if (entry.command != null) {
                assertNotNull("no flag key for " + entry.id, entry.flagKey);
            }
        }
    }

    @Test
    public void unknownIdsReturnNull() {
        assertNull(PackageCatalog.byId(null));
        assertNull(PackageCatalog.byId("definitely-not-a-package"));
    }

    @Test
    public void packageLabelJoinsWithComma() {
        PackageCatalog.Entry entry = PackageCatalog.byId("typescript");
        assertNotNull(entry);
        assertEquals(String.join(", ", entry.packages), entry.packageLabel());
    }
}
