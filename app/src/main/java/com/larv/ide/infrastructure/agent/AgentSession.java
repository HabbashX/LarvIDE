package com.larv.ide.infrastructure.agent;

import java.util.ArrayList;
import java.util.List;

/**
 * A chat thread with the agent. Each session owns its whole conversation
 * (memory), its project and its cumulative token counters, and is persisted
 * as one JSON file by {@link AgentStore}.
 */
public final class AgentSession {

    public String id;
    public String title;
    public String projectPath;
    public long createdAt;
    public long updatedAt;

    /** Cumulative counters over the whole session. */
    public long promptTokens;
    public long completionTokens;

    /** Estimated context size of the last request. */
    public int lastContextTokens;

    /**
     * Compressed memory of earlier turns that no longer fit the context
     * window. It is sent in the system prompt and shown as a chip in the UI.
     */
    public String summary;

    /** Index in {@link #messages} up to which {@link #summary} covers. */
    public int summarizedUpTo;

    /** Model used for the last turn, for display only. */
    public String model;

    public List<AgentMessage> messages = new ArrayList<>();

    public AgentSession() {
    }

    public AgentSession(String id, String projectPath) {
        this.id = id;
        this.projectPath = projectPath;
        this.createdAt = System.currentTimeMillis();
        this.updatedAt = createdAt;
        this.title = "New session";
        this.messages = new ArrayList<>();
    }

    public boolean isEmpty() {
        return messages == null || messages.isEmpty();
    }

    public int messageCount() {
        return messages == null ? 0 : messages.size();
    }

    /** Derive a readable title from the first user message. */
    public void maybeTitleFromFirstMessage() {
        if (title != null && !"New session".equals(title)) return;
        if (messages == null) return;
        for (AgentMessage m : messages) {
            if (m.isUser() && m.content != null && !m.content.trim().isEmpty()) {
                String text = m.content.trim().replaceAll("\\s+", " ");
                title = text.length() > 42 ? text.substring(0, 42) + "…" : text;
                return;
            }
        }
    }

    public AgentMessage lastAssistantWithText() {
        if (messages == null) return null;
        for (int i = messages.size() - 1; i >= 0; i--) {
            AgentMessage m = messages.get(i);
            if (m.isAssistant() && m.content != null && !m.content.isEmpty()) return m;
        }
        return null;
    }
}
