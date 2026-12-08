package com.larv.ide.infrastructure.agent;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The agent loop: send the conversation to the model, stream the answer,
 * run the tool calls it requests, append the results and repeat until the
 * model answers without asking for more tools (or the step limit is hit).
 */
public final class AgentEngine {

    public interface Listener {
        void onTextDelta(String delta);

        /** The assistant turn is final and already stored in the session. */
        void onAssistantCommitted(AgentMessage message);

        void onToolStarted(AgentMessage.ToolCall call);

        void onToolArgs(String callId, String args);

        void onToolFinished(AgentMessage.ToolCall call, String result, boolean error);

        /** Live output of a running command, for terminal-style cards. */
        default void onToolOutput(String callId, String chunk) {
        }

        /** Older turns were compressed into the session memory. */
        default void onSummaryUpdated(String summary) {
        }

        void onUsage(long promptTotal, long completionTotal);

        void onContext(int usedTokens, int windowTokens);

        void onStatus(String status);

        void onError(String message);

        void onFinished();
    }

    private volatile AgentClient activeClient;
    private final CommandRunner commandRunner;
    private AgentTools.Approval approval;
    /** Plan mode: mutating tools are refused until the user approves the plan. */
    private volatile boolean readOnly;

    public void setApproval(AgentTools.Approval approval) {
        this.approval = approval;
    }

    public void setReadOnly(boolean readOnly) {
        this.readOnly = readOnly;
    }

    public AgentEngine() {
        this(null);
    }

    public AgentEngine(CommandRunner commandRunner) {
        this.commandRunner = commandRunner;
    }

    /** Aborts the in-flight request; also set the cancelled flag you passed in. */
    public void cancel() {
        AgentClient c = activeClient;
        if (c != null) c.cancel();
    }

    public void run(AgentSession session, AgentConfig config, AgentStore store,
                    Listener listener, AtomicBoolean cancelled) {
        int maxOut = 4096;
        com.larv.ide.infrastructure.logging.AppLog.i("Agent",
            "Run started: " + config.model + " in " + session.projectPath);
        try {
            int steps = 0;
            while (!cancelled.get()) {
                if (steps >= Math.max(1, config.maxSteps)) {
                    listener.onStatus("Step limit reached");
                    break;
                }
                steps++;
                com.larv.ide.infrastructure.logging.AppLog.d("Agent",
                    "Turn " + steps + " (" + session.messages.size() + " messages)");

                AgentProvider provider = config.provider;
                AgentClient client = provider.usesAnthropicProtocol()
                    ? new AnthropicClient(config.baseUrl, config.apiKey, cancelled)
                    : new OpenAiClient(config.baseUrl, config.apiKey,
                        provider == AgentProvider.OPENAI || provider == AgentProvider.GROQ,
                        cancelled);
                activeClient = client;

                String system = AgentSystemPrompt.build(new File(session.projectPath),
                    session.summary);
                int budget = AgentContext.historyBudget(config.contextWindow,
                    TokenEstimator.estimate(system), maxOut);
                int keepFrom = AgentContext.fitStartIndex(session.messages, budget);
                if (keepFrom > session.summarizedUpTo) {
                    // Compress the turns that would be dropped so their gist
                    // survives in the system prompt instead of being lost.
                    List<AgentMessage> dropped = new ArrayList<>(
                        session.messages.subList(session.summarizedUpTo, keepFrom));
                    session.summary = AgentCompactor.digest(dropped, session.summary);
                    session.summarizedUpTo = keepFrom;
                    store.save(session);
                    listener.onSummaryUpdated(session.summary);
                    system = AgentSystemPrompt.build(new File(session.projectPath),
                        session.summary);
                    budget = AgentContext.historyBudget(config.contextWindow,
                        TokenEstimator.estimate(system), maxOut);
                }
                List<AgentMessage> history = AgentContext.fit(session.messages, budget);
                int contextUsed = TokenEstimator.estimate(system)
                    + TokenEstimator.estimateMessages(history);
                listener.onContext(contextUsed, config.contextWindow);
                listener.onStatus("Thinking");

                final StringBuilder text = new StringBuilder();
                final Map<String, AgentMessage.ToolCall> calls = new LinkedHashMap<>();
                final int[] usage = {-1, -1};
                final String[] finishReason = {null};
                final String[] error = {null};

                client.stream(new AgentRequest(config.model, system, history, maxOut),
                    new AgentStreamListener() {
                        @Override public void onText(String delta) {
                            text.append(delta);
                            listener.onTextDelta(delta);
                        }

                        @Override public void onToolCall(String id, String name) {
                            AgentMessage.ToolCall call =
                                new AgentMessage.ToolCall(id, name, "");
                            calls.put(id, call);
                            listener.onToolStarted(call);
                        }

                        @Override public void onToolArgs(String id, String delta) {
                            AgentMessage.ToolCall call = calls.get(id);
                            if (call == null) {
                                call = new AgentMessage.ToolCall(id, "unknown", "");
                                calls.put(id, call);
                                listener.onToolStarted(call);
                            }
                            call.arguments = (call.arguments == null ? "" : call.arguments)
                                + delta;
                            listener.onToolArgs(id, call.arguments);
                        }

                        @Override public void onUsage(int prompt, int completion) {
                            if (prompt >= 0) usage[0] = prompt;
                            if (completion >= 0) usage[1] = completion;
                        }

                        @Override public void onFinishReason(String reason) {
                            finishReason[0] = reason;
                        }

                        @Override public void onDone() {
                        }

                        @Override public void onError(String message) {
                            error[0] = message;
                        }
                    });
                activeClient = null;

                if (cancelled.get()) {
                    // Keep the partial answer instead of throwing it away.
                    if (text.length() > 0) {
                        AgentMessage partial = AgentMessage.assistant(text.toString());
                        synchronized (session.messages) {
                            session.messages.add(partial);
                        }
                        store.save(session);
                        listener.onAssistantCommitted(partial);
                    }
                    listener.onStatus("Stopped");
                    break;
                }
                if (error[0] != null) {
                    listener.onError(error[0]);
                    break;
                }

                AgentMessage assistant = AgentMessage.assistant(text.toString());
                if (!calls.isEmpty()) {
                    assistant.toolCalls = new ArrayList<>(calls.values());
                }
                synchronized (session.messages) {
                    session.messages.add(assistant);
                }
                session.model = config.model;
                if (usage[0] >= 0 || usage[1] >= 0) {
                    session.promptTokens += Math.max(0, usage[0]);
                    session.completionTokens += Math.max(0, usage[1]);
                } else {
                    session.promptTokens += contextUsed;
                    session.completionTokens += TokenEstimator.estimate(text.toString());
                }
                store.save(session);
                listener.onAssistantCommitted(assistant);
                listener.onUsage(session.promptTokens, session.completionTokens);

                int afterTurn = contextUsed + TokenEstimator.estimateMessage(assistant);

                if (!assistant.hasToolCalls()) {
                    if (isTruncated(finishReason[0])
                        && steps < Math.max(1, config.maxSteps)) {
                        // The model hit the output cap mid-answer: ask it to
                        // continue instead of silently ending with half a file.
                        AgentMessage nudge = AgentMessage.user(
                            "Your previous answer was cut off by the output token limit. "
                                + "Continue exactly where you stopped. "
                                + "Do not repeat anything already written.");
                        synchronized (session.messages) {
                            session.messages.add(nudge);
                        }
                        store.save(session);
                        listener.onStatus("Continuing");
                        continue;
                    }
                    session.lastContextTokens = afterTurn;
                    store.save(session);
                    listener.onContext(afterTurn, config.contextWindow);
                    break;
                }

                AgentTools tools = new AgentTools(new File(session.projectPath),
                    store.undoDir(session.id), commandRunner);
                tools.setApproval(approval);
                for (AgentMessage.ToolCall call : assistant.toolCalls) {
                    if (cancelled.get()) break;
                    listener.onStatus(toolStatus(call.name, call.arguments));
                    String result;
                    if (readOnly && isMutating(call.name)) {
                        result = "Error: plan mode is active. No files can be changed and "
                            + "no commands run until the user approves the plan.";
                    } else {
                        try {
                            result = tools.execute(call.name, call.arguments,
                                chunk -> listener.onToolOutput(call.id, chunk));
                        } catch (Exception e) {
                            result = "Error: " + e.getMessage();
                        }
                    }
                    boolean isError = result.startsWith("Error:");
                    result = capToolResult(result);
                    com.larv.ide.infrastructure.logging.AppLog.i("Agent",
                        call.name + (isError ? " failed" : " ok") + " ("
                            + (result == null ? 0 : result.length()) + " chars)");
                    AgentMessage toolMsg =
                        AgentMessage.toolResult(call.id, call.name, result, isError);
                    synchronized (session.messages) {
                        session.messages.add(toolMsg);
                    }
                    afterTurn += TokenEstimator.estimateMessage(toolMsg);
                    store.save(session);
                    listener.onToolFinished(call, result, isError);
                }
                session.lastContextTokens = afterTurn;
                store.save(session);
                listener.onContext(afterTurn, config.contextWindow);
            }
        } catch (Exception e) {
            String msg = e.getMessage();
            com.larv.ide.infrastructure.logging.AppLog.e("Agent", "Run error", e);
            listener.onError(msg == null || msg.isEmpty()
                ? e.getClass().getSimpleName() : msg);
        } finally {
            activeClient = null;
            com.larv.ide.infrastructure.logging.AppLog.i("Agent", "Run finished");
            listener.onFinished();
        }
    }

    /** Tool output is useful whole for small results, but a build log can be
     *  megabytes: keep the head and the tail so the error at the end survives. */
    private static final int MAX_TOOL_RESULT_CHARS = 24_000;

    static String capToolResult(String result) {
        if (result == null || result.length() <= MAX_TOOL_RESULT_CHARS) return result;
        int head = 18_000;
        int tail = MAX_TOOL_RESULT_CHARS - head;
        int omitted = result.length() - head - tail;
        return result.substring(0, head)
            + "\n… [" + omitted + " characters omitted to fit the context window; "
            + "re-read the file or command with a narrower scope if you need them]\n"
            + result.substring(result.length() - tail);
    }

    /** Tools that change the project or run code: blocked in plan mode. */
    static boolean isMutating(String toolName) {
        return AgentTools.WRITE_FILE.equals(toolName)
            || AgentTools.EDIT_FILE.equals(toolName)
            || AgentTools.RUN_COMMAND.equals(toolName);
    }

    /** True when the provider stopped because of the output token limit. */
    static boolean isTruncated(String finishReason) {
        return "length".equals(finishReason) || "max_tokens".equals(finishReason);
    }

    /** Short human status for the thinking row, e.g. "Reading Main.java". */
    public static String toolStatus(String name, String argsJson) {
        String path = "";
        String query = "";
        String command = "";
        try {
            JsonObject args = JsonParser.parseString(
                argsJson == null || argsJson.isEmpty() ? "{}" : argsJson).getAsJsonObject();
            if (args.has("path") && !args.get("path").isJsonNull()) {
                path = args.get("path").getAsString();
            }
            if (args.has("query") && !args.get("query").isJsonNull()) {
                query = args.get("query").getAsString();
            }
            if (args.has("command") && !args.get("command").isJsonNull()) {
                command = args.get("command").getAsString();
            }
        } catch (Exception ignored) {
        }
        switch (name == null ? "" : name) {
            case AgentTools.READ_FILE:
                return "Reading " + (path.isEmpty() ? "file" : path);
            case AgentTools.WRITE_FILE:
            case AgentTools.EDIT_FILE:
                return "Editing " + (path.isEmpty() ? "file" : path);
            case AgentTools.LIST_FILES:
                return "Listing " + (path.isEmpty() ? "project" : path);
            case AgentTools.SEARCH_TEXT:
                return "Searching \"" + query + "\"";
            case AgentTools.RUN_COMMAND:
                return "Running " + abbreviate(command, 48);
            case AgentTools.CONFIGURE_PROJECT:
                return "Updating project configuration";
            default:
                return "Running " + name;
        }
    }

    private static String abbreviate(String s, int max) {
        if (s == null) return "";
        s = s.trim().replaceAll("\\s+", " ");
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }
}
