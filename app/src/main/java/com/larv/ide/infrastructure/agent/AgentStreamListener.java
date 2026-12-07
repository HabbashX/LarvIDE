package com.larv.ide.infrastructure.agent;

/**
 * Streaming callbacks from a model client. Called on the network thread;
 * the agent engine forwards them to the UI on the main thread.
 */
public interface AgentStreamListener {

    void onText(String delta);

    /** A tool call started; {@code id} is stable for the whole call. */
    void onToolCall(String id, String name);

    /** A fragment of the JSON arguments of a tool call. */
    void onToolArgs(String id, String delta);

    /**
     * Token usage. Negative values mean "unknown" (e.g. Anthropic reports the
     * input tokens at the start and the output tokens at the end).
     */
    void onUsage(int promptTokens, int completionTokens);

    /**
     * Why the model stopped, as reported by the provider: "stop", "length",
     * "tool_calls", "max_tokens", ... Used to continue a truncated answer.
     */
    default void onFinishReason(String reason) {
    }

    void onDone();

    void onError(String message);
}
