package com.larv.ide.infrastructure.agent;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Provider, key and model settings for the Larv Agent.
 *
 * <p>Stored in app-private shared preferences. The API key never leaves the
 * device except as the auth header of the request to the chosen provider.
 */
public final class AgentConfig {

    public static final String PREFS = "agent_prefs";
    private static final String KEY_PROVIDER = "provider";
    private static final String KEY_API_KEY = "apiKey";
    private static final String KEY_MODEL = "model";
    private static final String KEY_BASE_URL = "baseUrl";
    private static final String KEY_MAX_STEPS = "maxSteps";
    public static final String KEY_LAST_SESSION = "lastSessionId";

    public AgentProvider provider = AgentProvider.OPENAI;
    public String apiKey = "";
    public String model = AgentProvider.OPENAI.defaultModel;
    public String baseUrl = AgentProvider.OPENAI.defaultBaseUrl;
    public int contextWindow = AgentProvider.OPENAI.defaultContextWindow;
    public int maxSteps = 12;

    public static AgentConfig load(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        AgentConfig c = new AgentConfig();
        c.provider = AgentProvider.fromId(p.getString(KEY_PROVIDER, AgentProvider.OPENAI.id));
        c.apiKey = p.getString(KEY_API_KEY, "");
        c.model = p.getString(KEY_MODEL, c.provider.defaultModel);
        c.baseUrl = p.getString(KEY_BASE_URL, c.provider.defaultBaseUrl);
        c.maxSteps = p.getInt(KEY_MAX_STEPS, 12);
        if (c.maxSteps < 1) c.maxSteps = 12;
        // The context window is never a user setting: derive it from the
        // provider's model catalog (or a known family) every time.
        c.resolveContextWindow(context);
        return c;
    }

    public void save(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROVIDER, provider.id)
            .putString(KEY_API_KEY, apiKey == null ? "" : apiKey.trim())
            .putString(KEY_MODEL, model == null ? "" : model.trim())
            .putString(KEY_BASE_URL, baseUrl == null ? "" : baseUrl.trim())
            .putInt(KEY_MAX_STEPS, maxSteps)
            .apply();
    }

    /**
     * Recomputes the context window from the provider's model catalog (cached
     * by {@link AgentModelCatalog}) or a known model family. The user never
     * types it.
     */
    public void resolveContextWindow(Context context) {
        java.util.List<AgentModelCatalog.ModelInfo> cached =
            AgentModelCatalog.loadCache(context, provider, baseUrl);
        contextWindow = AgentModelCatalog.resolveContextWindow(model, provider, cached);
    }

    /** True when enough is configured to run a request. */
    public boolean isReady() {
        return apiKey != null && !apiKey.trim().isEmpty()
            && model != null && !model.trim().isEmpty()
            && baseUrl != null && !baseUrl.trim().isEmpty();
    }

    public String missingField() {
        if (apiKey == null || apiKey.trim().isEmpty()) return "API key";
        if (baseUrl == null || baseUrl.trim().isEmpty()) return "Base URL";
        if (model == null || model.trim().isEmpty()) return "Model";
        return null;
    }
}
