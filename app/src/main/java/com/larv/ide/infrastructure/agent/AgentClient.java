package com.larv.ide.infrastructure.agent;

/** One provider protocol implementation. */
public interface AgentClient {

    void stream(AgentRequest request, AgentStreamListener listener) throws Exception;

    /** Aborts the in-flight request, if any. */
    void cancel();
}
