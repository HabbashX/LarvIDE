package com.larv.ide.infrastructure.agent;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AgentModelCatalogTest {

    @Test
    public void modelsUrlNormalizesEveryShape() {
        assertEquals("https://api.openai.com/v1/models",
            AgentModelCatalog.modelsUrl(AgentProvider.OPENAI, "https://api.openai.com/v1"));
        assertEquals("https://api.openai.com/v1/models",
            AgentModelCatalog.modelsUrl(AgentProvider.OPENAI, "https://api.openai.com/v1/"));
        assertEquals("https://api.openai.com/v1/models",
            AgentModelCatalog.modelsUrl(AgentProvider.OPENAI,
                "https://api.openai.com/v1/chat/completions"));
        assertEquals("https://api.anthropic.com/v1/models",
            AgentModelCatalog.modelsUrl(AgentProvider.ANTHROPIC,
                "https://api.anthropic.com/v1/messages"));
        assertEquals("https://openrouter.ai/api/v1/models",
            AgentModelCatalog.modelsUrl(AgentProvider.OPENROUTER,
                "https://openrouter.ai/api/v1"));
    }

    @Test
    public void parsesOpenRouterShapeWithContextLength() {
        String json = "{\"data\":["
            + "{\"id\":\"anthropic/claude-sonnet-4.5\",\"name\":\"Claude Sonnet 4.5\",\"context_length\":200000},"
            + "{\"id\":\"openai/gpt-4o-mini\",\"name\":\"GPT-4o mini\",\"context_length\":128000}"
            + "]}";
        List<AgentModelCatalog.ModelInfo> models = AgentModelCatalog.parseModels(json);
        assertEquals(2, models.size());
        assertEquals("anthropic/claude-sonnet-4.5", models.get(0).id);
        assertEquals(200_000, models.get(0).contextLength);
    }

    @Test
    public void parsesGroqContextWindow() {
        String json = "{\"data\":[{\"id\":\"llama-3.3-70b-versatile\","
            + "\"context_window\":131072}]}";
        List<AgentModelCatalog.ModelInfo> models = AgentModelCatalog.parseModels(json);
        assertEquals(1, models.size());
        assertEquals(131_072, models.get(0).contextLength);
    }

    @Test
    public void parsesBareArrayAndAnthropicShape() {
        List<AgentModelCatalog.ModelInfo> bare = AgentModelCatalog.parseModels(
            "[{\"id\":\"local-model\"}]");
        assertEquals(1, bare.size());
        assertEquals("local-model", bare.get(0).id);
        assertEquals(0, bare.get(0).contextLength);

        List<AgentModelCatalog.ModelInfo> claude = AgentModelCatalog.parseModels(
            "{\"data\":[{\"id\":\"claude-sonnet-4-5\",\"display_name\":\"Claude Sonnet 4.5\","
                + "\"type\":\"model\"}],\"has_more\":false}");
        assertEquals(1, claude.size());
        assertEquals("Claude Sonnet 4.5", claude.get(0).name);
    }

    @Test
    public void parsesNothingFromGarbage() {
        assertTrue(AgentModelCatalog.parseModels("not json").isEmpty());
        assertTrue(AgentModelCatalog.parseModels("").isEmpty());
        assertTrue(AgentModelCatalog.parseModels("{\"data\":{}}").isEmpty());
    }

    @Test
    public void duplicatesAreDropped() {
        List<AgentModelCatalog.ModelInfo> models = AgentModelCatalog.parseModels(
            "{\"data\":[{\"id\":\"a\"},{\"id\":\"a\"},{\"id\":\"b\"}]}");
        assertEquals(2, models.size());
    }

    @Test
    public void contextResolvesCatalogThenFamilyThenProvider() {
        List<AgentModelCatalog.ModelInfo> catalog = new ArrayList<>();
        catalog.add(new AgentModelCatalog.ModelInfo("claude-sonnet-4-5", "", 123_456));

        assertEquals(123_456, AgentModelCatalog.resolveContextWindow(
            "claude-sonnet-4-5", AgentProvider.ANTHROPIC, catalog));
        assertEquals(200_000, AgentModelCatalog.resolveContextWindow(
            "claude-opus-4", AgentProvider.ANTHROPIC, catalog));
        assertEquals(128_000, AgentModelCatalog.resolveContextWindow(
            "gpt-4o", AgentProvider.OPENAI, Collections.emptyList()));
        assertEquals(AgentProvider.GROQ.defaultContextWindow,
            AgentModelCatalog.resolveContextWindow(
                "totally-unknown-model", AgentProvider.GROQ, Collections.emptyList()));
        assertEquals(AgentProvider.CUSTOM.defaultContextWindow,
            AgentModelCatalog.resolveContextWindow(
                "mystery", AgentProvider.CUSTOM, Collections.emptyList()));
    }
}
