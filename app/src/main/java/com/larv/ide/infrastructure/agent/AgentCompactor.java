package com.larv.ide.infrastructure.agent;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Compresses conversation turns that no longer fit in the context window into
 * a short memory block.
 *
 * <p>The digest is deterministic (no extra model call or network round-trip):
 * it keeps what actually matters for continuing the work - what the user
 * asked, which files were edited, and where the last answer left off - and
 * merges it with the previous memory so nothing important is re-summarized
 * away. It is capped, because it travels in the system prompt of every turn.
 */
public final class AgentCompactor {

    public static final int MAX_SUMMARY_CHARS = 2200;

    private AgentCompactor() {
    }

    public static String digest(List<AgentMessage> dropped, String previousSummary) {
        StringBuilder body = new StringBuilder();
        Set<String> files = new LinkedHashSet<>();
        String lastAnswer = null;
        int users = 0;
        if (dropped != null) {
            for (AgentMessage m : dropped) {
                if (m == null) continue;
                if (m.isUser() && m.content != null && !m.content.trim().isEmpty()
                        && users < 6) {
                    body.append("User: ").append(oneLine(m.content, 160)).append('\n');
                    users++;
                } else if (m.isAssistant()) {
                    if (m.hasToolCalls()) {
                        for (AgentMessage.ToolCall c : m.toolCalls) {
                            if (AgentTools.WRITE_FILE.equals(c.name)) {
                                String path = pathOf(c.arguments);
                                if (path != null) files.add(path);
                            }
                        }
                    }
                    if (m.content != null && !m.content.trim().isEmpty()) {
                        lastAnswer = m.content;
                    }
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        boolean hasPrevious = previousSummary != null && !previousSummary.trim().isEmpty();
        if (hasPrevious) sb.append(previousSummary.trim()).append('\n');
        if (!hasPrevious) sb.append("[Earlier turns, compressed]\n");
        if (body.length() > 0) sb.append(body);
        if (!files.isEmpty()) {
            sb.append("Files edited: ").append(String.join(", ", files)).append('\n');
        }
        if (lastAnswer != null) {
            sb.append("Last answer: ").append(oneLine(lastAnswer, 260)).append('\n');
        }
        String out = sb.toString().trim();
        if (out.length() > MAX_SUMMARY_CHARS) {
            // Keep the newest part (what matters for continuing) and mark the cut.
            out = "\u2026" + out.substring(out.length() - (MAX_SUMMARY_CHARS - 1));
        }
        return out;
    }

    private static String pathOf(String args) {
        try {
            JsonObject o = JsonParser.parseString(
                args == null || args.isEmpty() ? "{}" : args).getAsJsonObject();
            return o.has("path") && !o.get("path").isJsonNull()
                ? o.get("path").getAsString() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String oneLine(String s, int max) {
        String t = s.trim().replaceAll("\\s+", " ");
        return t.length() > max ? t.substring(0, max) + "\u2026" : t;
    }
}
