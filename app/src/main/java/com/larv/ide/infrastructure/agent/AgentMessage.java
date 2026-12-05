package com.larv.ide.infrastructure.agent;

import java.util.ArrayList;
import java.util.List;

/**
 * One message in the agent conversation, in a provider-neutral shape.
 *
 * <p>Public fields (and no-arg constructor) so Gson can persist sessions
 * directly. Roles are {@code user}, {@code assistant} and {@code tool};
 * a tool result message carries {@link #toolCallId} and {@link #toolName}.
 */
public final class AgentMessage {

    public String role;
    public String content;

    /**
     * What the user typed, when it differs from what the model receives
     * (expanded slash command, attached @files). Rendered in the chat instead
     * of the full prompt.
     */
    public String display;

    public List<ToolCall> toolCalls;

    /** Set on tool-result messages. */
    public String toolCallId;
    public String toolName;
    public boolean toolError;

    public long createdAt;

    public AgentMessage() {
    }

    public AgentMessage(String role, String content) {
        this.role = role;
        this.content = content;
        this.createdAt = System.currentTimeMillis();
    }

    public static AgentMessage user(String text) {
        return new AgentMessage("user", text);
    }

    public static AgentMessage assistant(String text) {
        return new AgentMessage("assistant", text);
    }

    public static AgentMessage toolResult(String callId, String name, String result,
                                          boolean error) {
        AgentMessage m = new AgentMessage("tool", result);
        m.toolCallId = callId;
        m.toolName = name;
        m.toolError = error;
        return m;
    }

    public boolean isUser() {
        return "user".equals(role);
    }

    public boolean isAssistant() {
        return "assistant".equals(role);
    }

    public boolean isTool() {
        return "tool".equals(role);
    }

    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }

    /** Text to show in the chat (the typed text for expanded prompts). */
    public String displayText() {
        return display != null && !display.isEmpty() ? display : content;
    }

    public void addToolCall(ToolCall call) {
        if (toolCalls == null) toolCalls = new ArrayList<>();
        toolCalls.add(call);
    }

    /** A function call the model asked to run. */
    public static final class ToolCall {
        public String id;
        public String name;
        public String arguments;

        public ToolCall() {
        }

        public ToolCall(String id, String name, String arguments) {
            this.id = id;
            this.name = name;
            this.arguments = arguments;
        }
    }
}
