package com.larv.ide.infrastructure.agent;

import java.util.List;
import java.util.Locale;

/**
 * Cheap token estimate used for the context meter and for trimming history.
 *
 * <p>Providers report exact usage for completed requests; this estimator only
 * has to be good enough to decide what fits in the context window. Roughly
 * four ASCII characters per token, one token per non-ASCII character.
 */
public final class TokenEstimator {

    private TokenEstimator() {
    }

    public static int estimate(String text) {
        if (text == null || text.isEmpty()) return 0;
        int ascii = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) < 128) ascii++;
            else other++;
        }
        return (int) Math.ceil(ascii / 4.0) + other;
    }

    public static int estimateMessage(AgentMessage m) {
        if (m == null) return 0;
        int tokens = 4;
        tokens += estimate(m.content);
        if (m.toolCalls != null) {
            for (AgentMessage.ToolCall call : m.toolCalls) {
                tokens += 8 + estimate(call.name) + estimate(call.arguments);
            }
        }
        if (m.toolName != null) tokens += estimate(m.toolName);
        return tokens;
    }

    public static int estimateMessages(List<AgentMessage> messages) {
        int total = 0;
        if (messages == null) return 0;
        for (AgentMessage m : messages) total += estimateMessage(m);
        return total;
    }

    public static String format(long tokens) {
        if (tokens < 1000) return Long.toString(tokens);
        if (tokens < 1_000_000) {
            return String.format(Locale.US, "%.1fk", tokens / 1000.0);
        }
        return String.format(Locale.US, "%.1fM", tokens / 1_000_000.0);
    }
}
