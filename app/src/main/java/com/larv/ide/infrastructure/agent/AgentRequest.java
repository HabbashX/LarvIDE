package com.larv.ide.infrastructure.agent;

import java.util.List;

/** One model request: system prompt, trimmed history, tools, reply cap. */
public final class AgentRequest {

    public final String model;
    public final String system;
    public final List<AgentMessage> messages;
    public final int maxTokens;
    public final double temperature;

    public AgentRequest(String model, String system, List<AgentMessage> messages,
                        int maxTokens) {
        this(model, system, messages, maxTokens, 0.2);
    }

    public AgentRequest(String model, String system, List<AgentMessage> messages,
                        int maxTokens, double temperature) {
        this.model = model;
        this.system = system;
        this.messages = messages;
        this.maxTokens = maxTokens;
        this.temperature = temperature;
    }
}
