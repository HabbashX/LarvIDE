package com.larv.ide.infrastructure.agent;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * OpenAI chat-completions client. Works with OpenAI, Groq, OpenRouter and any
 * other server that implements the same streaming protocol, including tool
 * calls.
 */
public final class OpenAiClient implements AgentClient {

    private static final Gson GSON = new Gson();

    private final String endpoint;
    private final String apiKey;
    private final boolean includeUsage;
    private final AtomicBoolean cancelled;

    private volatile HttpURLConnection connection;

    public OpenAiClient(String baseUrl, String apiKey, boolean includeUsage,
                        AtomicBoolean cancelled) {
        this.endpoint = normalizeEndpoint(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.includeUsage = includeUsage;
        this.cancelled = cancelled;
    }

    static String normalizeEndpoint(String baseUrl) {
        String u = baseUrl == null ? "" : baseUrl.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/chat/completions")) return u;
        return u + "/chat/completions";
    }

    @Override
    public void stream(AgentRequest request, AgentStreamListener listener) throws Exception {
        JsonObject body = buildBody(request);
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        for (int attempt = 1; ; attempt++) {
            if (cancelled.get()) throw new IOException("Cancelled");
            HttpURLConnection con = (HttpURLConnection) new URL(endpoint).openConnection();
            connection = con;
            int code;
            try {
                con.setRequestMethod("POST");
                con.setConnectTimeout(20_000);
                con.setReadTimeout(180_000);
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json");
                con.setRequestProperty("Accept", "text/event-stream");
                con.setRequestProperty("Authorization", "Bearer " + apiKey);
                if (endpoint.contains("openrouter.ai")) {
                    con.setRequestProperty("X-Title", "Larv Code");
                }
                con.setFixedLengthStreamingMode(payload.length);
                try (OutputStream os = con.getOutputStream()) {
                    os.write(payload);
                }
                code = con.getResponseCode();
            } catch (IOException e) {
                // Connection refused, timeout before any data: safe to retry.
                con.disconnect();
                connection = null;
                if (attempt >= RetrySupport.MAX_ATTEMPTS) throw e;
                RetrySupport.sleep(RetrySupport.backoffMillis(attempt, null), cancelled);
                continue;
            }
            if (code >= 400) {
                String errorBody = readAll(con);
                String retryAfter = con.getHeaderField("Retry-After");
                con.disconnect();
                connection = null;
                if (RetrySupport.retryableStatus(code)
                    && attempt < RetrySupport.MAX_ATTEMPTS) {
                    RetrySupport.sleep(
                        RetrySupport.backoffMillis(attempt, retryAfter), cancelled);
                    continue;
                }
                throw new IOException(friendlyError(code, errorBody));
            }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    con.getInputStream(), StandardCharsets.UTF_8))) {
                // Never retried once streaming started: text would repeat.
                parseSse(r, listener);
            } finally {
                connection = null;
                con.disconnect();
            }
            return;
        }
    }

    @Override
    public void cancel() {
        cancelled.set(true);
        HttpURLConnection c = connection;
        if (c != null) {
            try {
                c.disconnect();
            } catch (Exception ignored) {
            }
        }
    }

    /* --------------------------------------------------------------------- */

    private JsonObject buildBody(AgentRequest request) {
        JsonObject body = new JsonObject();
        body.addProperty("model", request.model);
        body.addProperty("stream", true);
        body.addProperty("temperature", request.temperature);
        body.addProperty("max_tokens", request.maxTokens);

        JsonArray messages = new JsonArray();
        if (request.system != null && !request.system.isEmpty()) {
            JsonObject sys = new JsonObject();
            sys.addProperty("role", "system");
            sys.addProperty("content", request.system);
            messages.add(sys);
        }
        for (AgentMessage m : request.messages) {
            messages.add(toWire(m));
        }
        body.add("messages", messages);

        JsonArray tools = new JsonArray();
        for (AgentTools.ToolSpec spec : AgentTools.specs()) {
            JsonObject fn = new JsonObject();
            fn.addProperty("name", spec.name);
            fn.addProperty("description", spec.description);
            fn.add("parameters", GSON.toJsonTree(spec.parameters));
            JsonObject tool = new JsonObject();
            tool.addProperty("type", "function");
            tool.add("function", fn);
            tools.add(tool);
        }
        body.add("tools", tools);

        if (includeUsage) {
            JsonObject opts = new JsonObject();
            opts.addProperty("include_usage", true);
            body.add("stream_options", opts);
        }
        return body;
    }

    private static JsonObject toWire(AgentMessage m) {
        JsonObject o = new JsonObject();
        if (m.isTool()) {
            o.addProperty("role", "tool");
            o.addProperty("tool_call_id", m.toolCallId == null ? "" : m.toolCallId);
            o.addProperty("content", m.content == null ? "" : m.content);
            return o;
        }
        if (m.isAssistant()) {
            o.addProperty("role", "assistant");
            if (m.content != null && !m.content.isEmpty()) {
                o.addProperty("content", m.content);
            } else if (!m.hasToolCalls()) {
                o.addProperty("content", "");
            }
            if (m.hasToolCalls()) {
                JsonArray calls = new JsonArray();
                for (AgentMessage.ToolCall c : m.toolCalls) {
                    JsonObject fn = new JsonObject();
                    fn.addProperty("name", c.name);
                    fn.addProperty("arguments",
                        c.arguments == null || c.arguments.isEmpty() ? "{}" : c.arguments);
                    JsonObject call = new JsonObject();
                    call.addProperty("id", c.id);
                    call.addProperty("type", "function");
                    call.add("function", fn);
                    calls.add(call);
                }
                o.add("tool_calls", calls);
            }
            return o;
        }
        o.addProperty("role", "user");
        o.addProperty("content", m.content == null ? "" : m.content);
        return o;
    }

    private void parseSse(BufferedReader reader, AgentStreamListener listener)
            throws Exception {
        Map<Integer, String> idByIndex = new HashMap<>();
        Set<String> started = new HashSet<>();
        StringBuilder raw = new StringBuilder();
        boolean sawData = false;
        String line;
        while ((line = reader.readLine()) != null) {
            if (raw.length() < 2_000_000) raw.append(line).append('\n');
            if (cancelled.get()) break;
            if (!line.startsWith("data:")) continue;
            sawData = true;
            String data = line.substring(5).trim();
            if (data.isEmpty()) continue;
            if ("[DONE]".equals(data)) break;
            JsonObject json;
            try {
                json = JsonParser.parseString(data).getAsJsonObject();
            } catch (Exception malformed) {
                continue;
            }
            if (json.has("error") && !json.get("error").isJsonNull()) {
                throw new IOException(errorMessage(json.get("error")));
            }
            JsonArray choices = json.has("choices") && json.get("choices").isJsonArray()
                ? json.getAsJsonArray("choices") : null;
            if (choices != null && choices.size() > 0) {
                JsonObject choice = choices.get(0).getAsJsonObject();
                if (choice.has("finish_reason") && !choice.get("finish_reason").isJsonNull()) {
                    listener.onFinishReason(choice.get("finish_reason").getAsString());
                }
                JsonObject delta = choice.has("delta") && choice.get("delta").isJsonObject()
                    ? choice.getAsJsonObject("delta") : null;
                if (delta != null) {
                    if (delta.has("content") && !delta.get("content").isJsonNull()) {
                        listener.onText(delta.get("content").getAsString());
                    }
                    JsonArray calls = delta.has("tool_calls")
                        && delta.get("tool_calls").isJsonArray()
                        ? delta.getAsJsonArray("tool_calls") : null;
                    if (calls != null) {
                        for (JsonElement el : calls) {
                            JsonObject tc = el.getAsJsonObject();
                            int index = tc.has("index") ? tc.get("index").getAsInt() : 0;
                            if (tc.has("id") && !tc.get("id").isJsonNull()) {
                                idByIndex.put(index, tc.get("id").getAsString());
                            }
                            String id = idByIndex.get(index);
                            if (id == null) {
                                id = "call_" + index;
                                idByIndex.put(index, id);
                            }
                            JsonObject fn = tc.has("function")
                                && tc.get("function").isJsonObject()
                                ? tc.getAsJsonObject("function") : null;
                            String name = fn != null && fn.has("name")
                                && !fn.get("name").isJsonNull()
                                ? fn.get("name").getAsString() : null;
                            if (name != null && !name.isEmpty() && started.add(id)) {
                                listener.onToolCall(id, name);
                            }
                            if (fn != null && fn.has("arguments")
                                && !fn.get("arguments").isJsonNull()) {
                                String args = fn.get("arguments").getAsString();
                                if (!args.isEmpty()) listener.onToolArgs(id, args);
                            }
                        }
                    }
                }
            }
            if (json.has("usage") && json.get("usage").isJsonObject()) {
                JsonObject usage = json.getAsJsonObject("usage");
                listener.onUsage(intOr(usage, "prompt_tokens"),
                    intOr(usage, "completion_tokens"));
            }
        }
        if (!sawData) parseWholeBody(raw.toString(), listener);
        listener.onDone();
    }

    /**
     * Some OpenAI-compatible servers ignore {@code stream:true} and answer with
     * one JSON document. Handle that instead of showing an empty reply.
     */
    private void parseWholeBody(String raw, AgentStreamListener listener) throws IOException {
        String body = raw.trim();
        if (body.isEmpty()) return;
        JsonObject json;
        try {
            json = JsonParser.parseString(body).getAsJsonObject();
        } catch (Exception notJson) {
            return;
        }
        if (json.has("error") && !json.get("error").isJsonNull()) {
            throw new IOException(errorMessage(json.get("error")));
        }
        JsonArray choices = json.has("choices") && json.get("choices").isJsonArray()
            ? json.getAsJsonArray("choices") : null;
        if (choices == null || choices.size() == 0) return;
        JsonObject message = choices.get(0).getAsJsonObject().has("message")
            && choices.get(0).getAsJsonObject().get("message").isJsonObject()
            ? choices.get(0).getAsJsonObject().getAsJsonObject("message") : null;
        if (message == null) return;
        if (message.has("content") && !message.get("content").isJsonNull()) {
            listener.onText(message.get("content").getAsString());
        }
        if (message.has("tool_calls") && message.get("tool_calls").isJsonArray()) {
            for (JsonElement el : message.getAsJsonArray("tool_calls")) {
                JsonObject tc = el.getAsJsonObject();
                String id = tc.has("id") ? tc.get("id").getAsString() : "call_0";
                JsonObject fn = tc.has("function") ? tc.getAsJsonObject("function") : null;
                if (fn == null) continue;
                listener.onToolCall(id, fn.get("name").getAsString());
                if (fn.has("arguments") && !fn.get("arguments").isJsonNull()) {
                    listener.onToolArgs(id, fn.get("arguments").getAsString());
                }
            }
        }
        if (json.has("usage") && json.get("usage").isJsonObject()) {
            JsonObject usage = json.getAsJsonObject("usage");
            listener.onUsage(intOr(usage, "prompt_tokens"), intOr(usage, "completion_tokens"));
        }
    }

    /* --------------------------------------------------------------------- */

    private static int intOr(JsonObject o, String key) {
        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static String errorMessage(JsonElement error) {
        if (error == null || error.isJsonNull()) return "unknown provider error";
        if (error.isJsonObject()) {
            JsonObject o = error.getAsJsonObject();
            if (o.has("message")) return o.get("message").getAsString();
        }
        return error.toString();
    }

    private static String friendlyError(int code, String body) {
        String message = null;
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            if (o.has("error")) {
                JsonElement e = o.get("error");
                if (e.isJsonObject() && e.getAsJsonObject().has("message")) {
                    message = e.getAsJsonObject().get("message").getAsString();
                } else if (e.isJsonPrimitive()) {
                    message = e.getAsString();
                }
            } else if (o.has("message")) {
                message = o.get("message").getAsString();
            }
        } catch (Exception ignored) {
        }
        if (message == null || message.isEmpty()) {
            message = body == null ? "request failed" : body.trim();
        }
        if (message.length() > 500) message = message.substring(0, 500) + "…";
        return "HTTP " + code + ": " + message;
    }

    private static String readAll(HttpURLConnection con) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                con.getErrorStream() != null ? con.getErrorStream() : con.getInputStream(),
                StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
