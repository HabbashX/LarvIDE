package com.larv.ide.infrastructure.agent;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps a conversation inside the model's context window.
 *
 * <p>History is trimmed in whole "turns": an assistant message that requested
 * tools is never separated from its tool results, and a tool result is never
 * kept without the call that produced it. The newest turn is always kept even
 * when it alone exceeds the budget - dropping it would leave nothing to send.
 */
public final class AgentContext {

    private AgentContext() {
    }

    public static List<AgentMessage> fit(List<AgentMessage> messages, int budgetTokens) {
        if (messages == null || messages.isEmpty()) return new ArrayList<>();
        int start = fitStartIndex(messages, budgetTokens);
        return new ArrayList<>(messages.subList(start, messages.size()));
    }

    /**
     * Index of the first message that fits the budget. Everything before it
     * was dropped and can be compressed into the session's memory summary.
     */
    public static int fitStartIndex(List<AgentMessage> messages, int budgetTokens) {
        if (messages == null || messages.isEmpty()) return 0;
        if (budgetTokens <= 0) return 0;

        // Group boundaries: [start, end) ranges that must stay together.
        List<int[]> groups = new ArrayList<>();
        int i = 0;
        while (i < messages.size()) {
            int start = i;
            AgentMessage m = messages.get(i);
            i++;
            if (m.isAssistant() && m.hasToolCalls()) {
                while (i < messages.size() && messages.get(i).isTool()) i++;
            }
            groups.add(new int[]{start, i});
        }

        int total = 0;
        int keepFromGroup = groups.size();
        for (int g = groups.size() - 1; g >= 0; g--) {
            int[] range = groups.get(g);
            int cost = 0;
            for (int k = range[0]; k < range[1]; k++) {
                cost += TokenEstimator.estimateMessage(messages.get(k));
            }
            if (total + cost > budgetTokens && keepFromGroup < groups.size()) break;
            total += cost;
            keepFromGroup = g;
        }

        return groups.get(keepFromGroup)[0];
    }

    /**
     * Budget available for history after reserving the system prompt and the
     * reply. Keeps a little headroom for provider-side message overhead.
     */
    public static int historyBudget(int contextWindow, int systemTokens, int maxReplyTokens) {
        int budget = contextWindow - systemTokens - maxReplyTokens - 512;
        return Math.max(1024, budget);
    }
}
