package com.larv.ide.infrastructure.agent;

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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Anthropic Messages API client (Claude), streaming with tool use.
 *
 * <p>Anthropic wants alternating user/assistant turns, tool results inside a
 * user turn, and the conversation to start with the user, so the neutral
 * history is converted and consecutive same-role turns are merged.
 */
public final class AnthropicClient implements AgentClient {

    private static final String API_VERSION = "2023-06-01";
    private static final com.google.gson.Gson GSON = new com.google.gson.Gson();

    private final String endpoint;
    private final String apiKey;
    private final AtomicBoolean cancelled;

    private volatile HttpURLConnection connection;

    public AnthropicClient(String baseUrl, String apiKey, AtomicBoolean cancelled) {
        this.endpoint = normalizeEndpoint(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.cancelled = cancelled;
    }

    static String normalizeEndpoint(String baseUrl) {
        String u = baseUrl == null ? "" : baseUrl.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/messages")) return u;
        return u + "/messages";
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
                con.setRequestProperty("x-api-key", apiKey);
                con.setRequestProperty("anthropic-version", API_VERSION);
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
        body.addProperty("max_tokens", request.maxTokens);
        body.addProperty("stream", true);
        if (request.system != null && !request.system.isEmpty()) {
            body.addProperty("system", request.system);
        }
        body.addProperty("temperature", request.temperature);
        body.add("messages", buildMessages(request.messages));

        JsonArray tools = new JsonArray();
        for (AgentTools.ToolSpec spec : AgentTools.specs()) {
            JsonObject t = new JsonObject();
            t.addProperty("name", spec.name);
            t.addProperty("description", spec.description);
            t.add("input_schema", GSON.toJsonTree(spec.parameters));
            tools.add(t);
        }
        body.add("tools", tools);
        return body;
    }

    private JsonArray buildMessages(List<AgentMessage> messages) {
        List<JsonObject> turns = new ArrayList<>();
        for (AgentMessage m : messages) {
            if (m.isTool()) {
                JsonObject block = new JsonObject();
                block.addProperty("type", "tool_result");
                block.addProperty("tool_use_id", m.toolCallId == null ? "" : m.toolCallId);
                block.addProperty("content", m.content == null ? "" : m.content);
                if (m.toolError) block.addProperty("is_error", true);
                JsonArray blocks = new JsonArray();
                blocks.add(block);
                addTurn(turns, "user", blocks);
            } else if (m.isAssistant()) {
                JsonArray blocks = new JsonArray();
                if (m.content != null && !m.content.isEmpty()) {
                    JsonObject text = new JsonObject();
                    text.addProperty("type", "text");
                    text.addProperty("text", m.content);
                    blocks.add(text);
                }
                if (m.hasToolCalls()) {
                    for (AgentMessage.ToolCall c : m.toolCalls) {
                        JsonObject use = new JsonObject();
                        use.addProperty("type", "tool_use");
                        use.addProperty("id", c.id);
                        use.addProperty("name", c.name);
                        JsonElement input;
                        try {
                            input = JsonParser.parseString(
                                c.arguments == null || c.arguments.isEmpty()
                                    ? "{}" : c.arguments);
                        } catch (Exception badJson) {
                            input = new JsonObject();
                        }
                        use.add("input", input);
                        blocks.add(use);
                    }
                }
                if (blocks.size() > 0) addTurn(turns, "assistant", blocks);
            } else {
                addTurn(turns, "user", m.content == null ? "" : m.content);
            }
        }
        // Anthropic expects a user turn first.
        if (!turns.isEmpty()
                && "assistant".equals(turns.get(0).get("role").getAsString())) {
            JsonObject first = new JsonObject();
            first.addProperty("role", "user");
            first.addProperty("content",
                "[Earlier conversation was trimmed to fit the context window.]");
            turns.add(0, first);
        }
        JsonArray arr = new JsonArray();
        for (JsonObject turn : turns) arr.add(turn);
        return arr;
    }

    private void addTurn(List<JsonObject> turns, String role, Object content) {
        if (!turns.isEmpty()) {
            JsonObject last = turns.get(turns.size() - 1);
            if (role.equals(last.get("role").getAsString())) {
                JsonArray merged = new JsonArray();
                appendBlocks(merged, last.get("content"));
                appendBlocks(merged, content);
                last.add("content", merged);
                return;
            }
        }
        JsonObject turn = new JsonObject();
        turn.addProperty("role", role);
        if (content instanceof String) {
            turn.addProperty("content", (String) content);
        } else {
            turn.add("content", (JsonArray) content);
        }
        turns.add(turn);
    }

    private static void appendBlocks(JsonArray target, Object content) {
        if (content instanceof JsonArray) {
            for (JsonElement e : (JsonArray) content) target.add(e);
        } else if (content instanceof JsonElement) {
            JsonElement e = (JsonElement) content;
            if (e.isJsonArray()) {
                for (JsonElement x : e.getAsJsonArray()) target.add(x);
            } else {
                JsonObject text = new JsonObject();
                text.addProperty("type", "text");
                text.addProperty("text", e.getAsString());
                target.add(text);
            }
        } else {
            JsonObject text = new JsonObject();
            text.addProperty("type", "text");
            text.addProperty("text", String.valueOf(content));
            target.add(text);
        }
    }

    private void parseSse(BufferedReader reader, AgentStreamListener listener)
            throws Exception {
        Map<Integer, String> idByIndex = new HashMap<>();
        String line;
        while ((line = reader.readLine()) != null) {
            if (cancelled.get()) break;
            if (!line.startsWith("data:")) continue;
            String data = line.substring(5).trim();
            if (data.isEmpty()) continue;
            JsonObject json;
            try {
                json = JsonParser.parseString(data).getAsJsonObject();
            } catch (Exception malformed) {
                continue;
            }
            String type = json.has("type") ? json.get("type").getAsString() : "";
            switch (type) {
                case "message_start": {
                    JsonObject message = json.has("message")
                        && json.get("message").isJsonObject()
                        ? json.getAsJsonObject("message") : null;
                    JsonObject usage = message != null && message.has("usage")
                        && message.get("usage").isJsonObject()
                        ? message.getAsJsonObject("usage") : null;
                    if (usage != null) {
                        listener.onUsage(intOr(usage, "input_tokens"), -1);
                    }
                    break;
                }
                case "content_block_start": {
                    int index = json.has("index") ? json.get("index").getAsInt() : 0;
                    JsonObject block = json.has("content_block")
                        && json.get("content_block").isJsonObject()
                        ? json.getAsJsonObject("content_block") : null;
                    if (block != null && "tool_use".equals(block.has("type")
                            ? block.get("type").getAsString() : "")) {
                        String id = block.get("id").getAsString();
                        String name = block.get("name").getAsString();
                        idByIndex.put(index, id);
                        listener.onToolCall(id, name);
                    }
                    break;
                }
                case "content_block_delta": {
                    int index = json.has("index") ? json.get("index").getAsInt() : 0;
                    JsonObject delta = json.has("delta")
                        && json.get("delta").isJsonObject()
                        ? json.getAsJsonObject("delta") : null;
                    if (delta == null || !delta.has("type")) break;
                    String deltaType = delta.get("type").getAsString();
                    if ("text_delta".equals(deltaType)) {
                        listener.onText(delta.get("text").getAsString());
                    } else if ("input_json_delta".equals(deltaType)) {
                        String id = idByIndex.get(index);
                        if (id != null && delta.has("partial_json")) {
                            listener.onToolArgs(id, delta.get("partial_json").getAsString());
                        }
                    }
                    break;
                }
                case "message_delta": {
                    JsonObject usage = json.has("usage") && json.get("usage").isJsonObject()
                        ? json.getAsJsonObject("usage") : null;
                    if (usage != null) listener.onUsage(-1, intOr(usage, "output_tokens"));
                    JsonObject delta = json.has("delta") && json.get("delta").isJsonObject()
                        ? json.getAsJsonObject("delta") : null;
                    if (delta != null && delta.has("stop_reason")
                        && !delta.get("stop_reason").isJsonNull()) {
                        listener.onFinishReason(delta.get("stop_reason").getAsString());
                    }
                    break;
                }
                case "error": {
                    JsonObject error = json.has("error") && json.get("error").isJsonObject()
                        ? json.getAsJsonObject("error") : null;
                    String msg = error != null && error.has("message")
                        ? error.get("message").getAsString() : "provider error";
                    throw new IOException(msg);
                }
                default:
                    break;
            }
        }
        listener.onDone();
    }

    /* --------------------------------------------------------------------- */

    private static int intOr(JsonObject o, String key) {
        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : 0;
        } catch (Exception e) {
            return 0;
        }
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
