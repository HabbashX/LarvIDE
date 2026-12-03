package com.larv.ide.infrastructure.setup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public class SetupConfigTest {

    @Test
    public void eachLanguageMapsToOnePackage() {
        Map<SetupConfig.Language, String> map = SetupConfig.packagesFor(
            Arrays.asList(SetupConfig.Language.values()));
        assertEquals(SetupConfig.Language.values().length, map.size());
        assertEquals("openjdk-17", map.get(SetupConfig.Language.JAVA));
        assertEquals("clang", map.get(SetupConfig.Language.CPP));
        assertEquals("python", map.get(SetupConfig.Language.PYTHON));
        assertEquals("nodejs", map.get(SetupConfig.Language.NODE));
        assertEquals("golang", map.get(SetupConfig.Language.GO));
        assertEquals("php", map.get(SetupConfig.Language.PHP));
        assertEquals("ruby", map.get(SetupConfig.Language.RUBY));
        assertEquals("rust", map.get(SetupConfig.Language.RUST));
        assertEquals("perl", map.get(SetupConfig.Language.PERL));
        assertEquals("lua", map.get(SetupConfig.Language.LUA));
    }

    @Test
    public void duplicatesCollapse() {
        Map<SetupConfig.Language, String> map = SetupConfig.packagesFor(
            Arrays.asList(SetupConfig.Language.JAVA, SetupConfig.Language.JAVA));
        assertEquals(1, map.size());
    }

    @Test
    public void emptySelectionInstallsNothing() {
        assertTrue(SetupConfig.packagesFor(Collections.emptyList()).isEmpty());
        assertTrue(SetupConfig.packagesFor(null).isEmpty());
    }

    @Test
    public void storedNamesRoundTrip() {
        List<SetupConfig.Language> langs = Arrays.asList(
            SetupConfig.Language.JAVA, SetupConfig.Language.PYTHON);
        java.util.Set<String> stored = SetupConfig.storeNames(langs);
        List<SetupConfig.Language> back = SetupConfig.parseStored(stored);
        assertEquals(langs, back);
    }

    @Test
    public void entryFilesCoverAllLanguages() {
        assertEquals("Main.java",
            SetupConfig.entryFileName(SetupConfig.Language.JAVA));
        assertEquals("main.cpp",
            SetupConfig.entryFileName(SetupConfig.Language.CPP));
        assertEquals("main.py",
            SetupConfig.entryFileName(SetupConfig.Language.PYTHON));
        assertEquals("index.js",
            SetupConfig.entryFileName(SetupConfig.Language.NODE));
        assertEquals("main.go",
            SetupConfig.entryFileName(SetupConfig.Language.GO));
        assertEquals("index.php",
            SetupConfig.entryFileName(SetupConfig.Language.PHP));
        assertEquals("main.rb",
            SetupConfig.entryFileName(SetupConfig.Language.RUBY));
        assertEquals("main.rs",
            SetupConfig.entryFileName(SetupConfig.Language.RUST));
        assertEquals("main.pl",
            SetupConfig.entryFileName(SetupConfig.Language.PERL));
        assertEquals("main.lua",
            SetupConfig.entryFileName(SetupConfig.Language.LUA));
        assertEquals(null, SetupConfig.entryFileName(null));
    }

    @Test
    public void unknownStoredNamesAreDropped() {
        java.util.Set<String> stored = new java.util.LinkedHashSet<>(
            Arrays.asList("JAVA", "COBOL"));
        List<SetupConfig.Language> back = SetupConfig.parseStored(stored);
        assertEquals(Collections.singletonList(SetupConfig.Language.JAVA), back);
    }
}
