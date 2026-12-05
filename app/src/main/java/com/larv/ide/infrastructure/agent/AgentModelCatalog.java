package com.larv.ide.infrastructure.agent;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Discovers the models a provider offers and works out each model's context
 * window automatically.
 *
 * <p>Every provider exposes a {@code /models} endpoint. OpenRouter and Groq
 * include the context length in that response; for providers that don't
 * (OpenAI, Anthropic) a small table of well-known model families fills the gap,
 * falling back to the provider default. The list is cached on disk so the
 * picker works offline and the context meter has a value before the first
 * request.
 */
public final class AgentModelCatalog {

    private static final Gson GSON = new Gson();
    private static final String CACHE_PREFIX = "catalog.";

    /** One model advertised by a provider. Public fields for Gson. */
    public static final class ModelInfo {
        public String id;
        public String name;
        public int contextLength;

        public ModelInfo() {
        }

        public ModelInfo(String id, String name, int contextLength) {
            this.id = id;
            this.name = name;
            this.contextLength = contextLength;
        }

        @Override
        public String toString() {
            return contextLength > 0
                ? id + "  ·  " + TokenEstimator.format(contextLength)
                : id;
        }
    }

    private AgentModelCatalog() {
    }

    /* --------------------------------------------------------------------- */
    /* Endpoints                                                             */
    /* --------------------------------------------------------------------- */

    public static String modelsUrl(AgentProvider provider, String baseUrl) {
        String u = baseUrl == null ? "" : baseUrl.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/chat/completions")) {
            u = u.substring(0, u.length() - "/chat/completions".length());
        }
        if (u.endsWith("/messages")) {
            u = u.substring(0, u.length() - "/messages".length());
        }
        if (u.endsWith("/models")) return u;
        return u + "/models";
    }

    /* --------------------------------------------------------------------- */
    /* Fetch + parse                                                         */
    /* --------------------------------------------------------------------- */

    /** Blocking network call: run it off the main thread. */
    public static List<ModelInfo> fetch(AgentProvider provider, String baseUrl,
                                        String apiKey) throws Exception {
        String url = modelsUrl(provider, baseUrl);
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        try {
            con.setRequestMethod("GET");
            con.setConnectTimeout(15_000);
            con.setReadTimeout(25_000);
            con.setRequestProperty("Accept", "application/json");
            String key = apiKey == null ? "" : apiKey.trim();
            if (provider.usesAnthropicProtocol()) {
                con.setRequestProperty("x-api-key", key);
                con.setRequestProperty("anthropic-version", "2023-06-01");
            } else {
                con.setRequestProperty("Authorization", "Bearer " + key);
                if (url.contains("openrouter.ai")) {
                    con.setRequestProperty("X-Title", "Larv Code");
                }
            }
            int code = con.getResponseCode();
            if (code >= 400) {
                throw new IOException("HTTP " + code + ": " + readError(con));
            }
            StringBuilder body = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    con.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) body.append(line).append('\n');
            }
            return parseModels(body.toString());
        } finally {
            con.disconnect();
        }
    }

    /** Parses OpenAI/Anthropic-style {@code {"data":[...]}} (or a bare array). */
    public static List<ModelInfo> parseModels(String json) {
        List<ModelInfo> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JsonElement root = JsonParser.parseString(json);
            JsonElement data = root;
            if (root.isJsonObject() && root.getAsJsonObject().has("data")) {
                data = root.getAsJsonObject().get("data");
            }
            if (!data.isJsonArray()) return out;
            Set<String> seen = new HashSet<>();
            for (JsonElement el : data.getAsJsonArray()) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String id = firstString(o, "id", "model", "name");
                if (id == null || id.isEmpty() || !seen.add(id)) continue;
                String name = firstString(o, "name", "display_name", "id");
                int context = firstInt(o, "context_length", "context_window",
                    "max_context_length", "max_input_tokens", "input_token_limit",
                    "max_model_len");
                out.add(new ModelInfo(id, name == null ? id : name, context));
            }
        } catch (Exception ignored) {
        }
        Collections.sort(out, (a, b) -> a.id.compareToIgnoreCase(b.id));
        return out;
    }

    private static String firstString(JsonObject o, String... keys) {
        for (String key : keys) {
            if (o.has(key) && !o.get(key).isJsonNull()) {
                try {
                    return o.get(key).getAsString();
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    private static int firstInt(JsonObject o, String... keys) {
        for (String key : keys) {
            if (o.has(key) && !o.get(key).isJsonNull()) {
                try {
                    return o.get(key).getAsInt();
                } catch (Exception ignored) {
                }
            }
        }
        return 0;
    }

    private static String readError(HttpURLConnection con) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                con.getErrorStream() != null ? con.getErrorStream() : con.getInputStream(),
                StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            String text = sb.toString();
            try {
                JsonObject o = JsonParser.parseString(text).getAsJsonObject();
                if (o.has("error")) {
                    JsonElement e = o.get("error");
                    if (e.isJsonObject() && e.getAsJsonObject().has("message")) {
                        return e.getAsJsonObject().get("message").getAsString();
                    }
                    return e.toString();
                }
            } catch (Exception ignored) {
            }
            return text;
        } catch (Exception e) {
            return "request failed";
        }
    }

    /* --------------------------------------------------------------------- */
    /* Cache                                                                 */
    /* --------------------------------------------------------------------- */

    private static String cacheKey(AgentProvider provider) {
        return CACHE_PREFIX + provider.id;
    }

    public static List<ModelInfo> loadCache(Context context, AgentProvider provider,
                                            String baseUrl) {
        List<ModelInfo> out = new ArrayList<>();
        String raw = prefs(context).getString(cacheKey(provider), null);
        if (raw == null) return out;
        try {
            JsonObject o = JsonParser.parseString(raw).getAsJsonObject();
            String cachedUrl = o.has("baseUrl") ? o.get("baseUrl").getAsString() : "";
            if (!normalize(baseUrl).equals(normalize(cachedUrl))) return out;
            JsonArray models = o.has("models") ? o.getAsJsonArray("models") : null;
            if (models == null) return out;
            for (JsonElement el : models) {
                ModelInfo m = GSON.fromJson(el, ModelInfo.class);
                if (m != null && m.id != null) out.add(m);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void saveCache(Context context, AgentProvider provider, String baseUrl,
                                 List<ModelInfo> models) {
        if (models == null) return;
        JsonObject o = new JsonObject();
        o.addProperty("baseUrl", normalize(baseUrl));
        o.add("models", GSON.toJsonTree(models));
        prefs(context).edit().putString(cacheKey(provider), o.toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(AgentConfig.PREFS, Context.MODE_PRIVATE);
    }

    private static String normalize(String url) {
        String u = url == null ? "" : url.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    /* --------------------------------------------------------------------- */
    /* Context window                                                        */
    /* --------------------------------------------------------------------- */

    /**
     * Context window for a model: exact catalog value first, then a table of
     * well-known families, then the provider default. Never a manual field.
     */
    public static int resolveContextWindow(String modelId, AgentProvider provider,
                                           List<ModelInfo> catalog) {
        if (modelId != null && catalog != null) {
            for (ModelInfo m : catalog) {
                if (m.id != null && m.id.equalsIgnoreCase(modelId.trim())
                        && m.contextLength > 0) {
                    return m.contextLength;
                }
            }
        }
        int known = heuristicContext(modelId);
        if (known > 0) return known;
        return provider == null ? 128_000 : provider.defaultContextWindow;
    }

    static int heuristicContext(String modelId) {
        if (modelId == null) return 0;
        String m = modelId.toLowerCase(Locale.ROOT);
        if (m.contains("claude")) return 200_000;
        if (m.contains("gemini")) return 1_000_000;
        if (m.contains("gpt-4.1") || m.contains("gpt-4-1")) return 1_000_000;
        if (m.contains("gpt-4o") || m.contains("gpt-4-turbo")) return 128_000;
        if (m.contains("gpt-4")) return 8_192;
        if (m.contains("gpt-3.5")) return 16_385;
        if (m.contains("o1") || m.contains("o3") || m.contains("o4")) return 200_000;
        if (m.contains("llama")) return 128_000;
        if (m.contains("deepseek")) return 128_000;
        if (m.contains("qwen")) return 128_000;
        if (m.contains("mistral") || m.contains("mixtral")) return 128_000;
        if (m.contains("gemma")) return 8_192;
        return 0;
    }
}
