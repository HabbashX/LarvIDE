package com.larv.ide.infrastructure.agent;

import java.util.function.Consumer;

/**
 * Runs a shell command for the agent inside the project's Linux environment.
 * Kept as an interface so {@link AgentTools} stays testable without Android.
 */
public interface CommandRunner {

    Result run(String command, long timeoutMs, Consumer<String> liveOutput) throws Exception;

    /** Exit code plus the captured (stderr-merged) output. */
    final class Result {
        public final int exitCode;
        public final String output;
        public final boolean truncated;
        public final boolean timedOut;
        public final boolean cancelled;

        public Result(int exitCode, String output, boolean truncated, boolean timedOut) {
            this(exitCode, output, truncated, timedOut, false);
        }

        public Result(int exitCode, String output, boolean truncated, boolean timedOut,
                      boolean cancelled) {
            this.exitCode = exitCode;
            this.output = output;
            this.truncated = truncated;
            this.timedOut = timedOut;
            this.cancelled = cancelled;
        }
    }
}
