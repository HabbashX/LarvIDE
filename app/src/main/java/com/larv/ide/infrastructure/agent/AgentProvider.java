package com.larv.ide.infrastructure.agent;

/**
 * A model provider the Larv Agent can talk to.
 *
 * <p>OpenAI, Groq, OpenRouter and custom endpoints all speak the OpenAI
 * chat-completions protocol; Anthropic has its own messages protocol.
 * Default model names are only hints - providers rename models often, so the
 * model field is always editable in the agent settings.
 */
public enum AgentProvider {

    OPENAI("openai", "OpenAI", "https://api.openai.com/v1",
        "gpt-4o-mini", false, 128_000),

    ANTHROPIC("anthropic", "Anthropic (Claude)", "https://api.anthropic.com/v1",
        "claude-sonnet-4-5", true, 200_000),

    GROQ("groq", "Groq", "https://api.groq.com/openai/v1",
        "llama-3.3-70b-versatile", false, 131_072),

    OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
        "anthropic/claude-sonnet-4.5", false, 200_000),

    CUSTOM("custom", "Custom (OpenAI-compatible)", "",
        "", false, 128_000);

    public final String id;
    public final String title;
    public final String defaultBaseUrl;
    public final String defaultModel;
    public final boolean anthropicProtocol;
    public final int defaultContextWindow;

    AgentProvider(String id, String title, String defaultBaseUrl,
                  String defaultModel, boolean anthropicProtocol,
                  int defaultContextWindow) {
        this.id = id;
        this.title = title;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultModel = defaultModel;
        this.anthropicProtocol = anthropicProtocol;
        this.defaultContextWindow = defaultContextWindow;
    }

    public static AgentProvider fromId(String id) {
        if (id != null) {
            for (AgentProvider p : values()) {
                if (p.id.equals(id)) return p;
            }
        }
        return OPENAI;
    }

    public boolean usesAnthropicProtocol() {
        return anthropicProtocol;
    }

    @Override
    public String toString() {
        return title;
    }
}
