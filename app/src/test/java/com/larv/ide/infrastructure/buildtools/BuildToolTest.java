package com.larv.ide.infrastructure.buildtools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.larv.ide.infrastructure.setup.SetupConfig;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class BuildToolTest {

    @Test
    public void everyLanguageHasAtLeastOneTool() {
        for (SetupConfig.Language language : SetupConfig.Language.values()) {
            List<BuildTool> tools = BuildTool.forLanguage(language);
            assertFalse("no build tool for " + language, tools.isEmpty());
            for (BuildTool tool : tools) {
                assertTrue(tool.title + " does not report " + language,
                    tool.supports(language));
            }
        }
    }

    @Test
    public void idsAreUnique() {
        Set<String> ids = new HashSet<>();
        for (BuildTool tool : BuildTool.all()) {
            assertTrue("duplicate tool id: " + tool.id, ids.add(tool.id));
            assertFalse("blank title for " + tool.id,
                tool.title == null || tool.title.trim().isEmpty());
            assertFalse("no packages for " + tool.id, tool.packages.isEmpty());
        }
    }

    @Test
    public void defaultToolIsFirstForLanguage() {
        for (SetupConfig.Language language : SetupConfig.Language.values()) {
            List<BuildTool> tools = BuildTool.forLanguage(language);
            assertNotNull(BuildTool.defaultFor(language));
            assertEquals(tools.get(0).id, BuildTool.defaultFor(language).id);
        }
    }

    @Test
    public void buildFilesMatchToolKinds() {
        assertEquals("build.gradle", BuildTool.byId("gradle").buildFileName);
        assertEquals(BuildTool.Kind.GRADLE, BuildTool.byId("gradle").kind);
        assertEquals("pom.xml", BuildTool.byId("maven").buildFileName);
        assertEquals("CMakeLists.txt", BuildTool.byId("cmake").buildFileName);
        assertEquals("Makefile", BuildTool.byId("make").buildFileName);
        assertEquals("package.json", BuildTool.byId("npm").buildFileName);
        assertEquals("Cargo.toml", BuildTool.byId("cargo").buildFileName);
        assertEquals("go.mod", BuildTool.byId("go").buildFileName);
        assertEquals("composer.json", BuildTool.byId("composer").buildFileName);
    }

    @Test
    public void plainCompilersHaveNoBuildFile() {
        for (String id : new String[]{"javac", "kotlinc", "clang", "python",
                "ruby", "perl", "lua", "scala", "groovy", "elixir", "ghc", "nim",
                "sqlite", "psql"}) {
            BuildTool tool = BuildTool.byId(id);
            assertNotNull(id, tool);
            assertNull(id + " should not scaffold a build file", tool.buildFileName);
            assertEquals(BuildTool.Kind.NONE, tool.kind);
        }
    }

    @Test
    public void sqlOffersBothClients() {
        List<BuildTool> tools = BuildTool.forLanguage(SetupConfig.Language.SQL);
        Set<String> ids = new HashSet<>();
        for (BuildTool tool : tools) ids.add(tool.id);
        assertTrue(ids.contains("sqlite"));
        assertTrue(ids.contains("psql"));
    }

    @Test
    public void javaFamilyOffersGradleAndMaven() {
        List<BuildTool> tools = BuildTool.forLanguage(SetupConfig.Language.JAVA);
        Set<String> ids = new HashSet<>();
        for (BuildTool tool : tools) ids.add(tool.id);
        assertTrue(ids.contains("javac"));
        assertTrue(ids.contains("gradle"));
        assertTrue(ids.contains("maven"));
    }

    @Test
    public void scaffoldingToolsVerifyABinaryButHaveNoPostInstallCommand() {
        for (String id : new String[]{"gradle", "maven", "cmake", "make", "uv",
                "npm", "go", "cargo", "composer", "swift", "dart", "zig"}) {
            BuildTool tool = BuildTool.byId(id);
            assertNotNull(id, tool);
            assertNull(id + " should not run a post-install command", tool.command);
            assertNotNull(id + " should verify a binary", tool.verifyBinary);
        }
        // Only npm-based language servers need a post-install command.
        BuildTool tsc = BuildTool.byId("tsc");
        assertEquals("npm install -g typescript", tsc.command);
        assertEquals("typescript", tsc.flagKey);
        assertEquals("tsc", tsc.verifyBinary);
    }

    @Test
    public void unknownIdsReturnNull() {
        assertNull(BuildTool.byId(null));
        assertNull(BuildTool.byId("no-such-tool"));
        assertTrue(BuildTool.forLanguage(null).isEmpty());
    }
}
