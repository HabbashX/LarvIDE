package com.larv.ide.infrastructure.agent;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class AgentContextTest {

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }

    @Test
    public void keepsNewestTurnAndDropsOldOnes() {
        List<AgentMessage> messages = new ArrayList<>();
        messages.add(AgentMessage.user(repeat("old ", 200)));
        messages.add(AgentMessage.assistant(repeat("answer ", 200)));
        messages.add(AgentMessage.user("new question"));

        List<AgentMessage> fitted = AgentContext.fit(messages, 40);
        assertEquals("new question", fitted.get(fitted.size() - 1).content);
        assertTrue(fitted.size() < messages.size());
    }

    @Test
    public void neverStartsWithAnOrphanToolResult() {
        List<AgentMessage> messages = new ArrayList<>();
        messages.add(AgentMessage.user("read it"));
        AgentMessage call = AgentMessage.assistant("");
        call.addToolCall(new AgentMessage.ToolCall("c1", AgentTools.READ_FILE, "{}"));
        messages.add(call);
        messages.add(AgentMessage.toolResult("c1", AgentTools.READ_FILE,
            repeat("x", 4000), false));
        messages.add(AgentMessage.assistant("done"));

        List<AgentMessage> fitted = AgentContext.fit(messages, 30);
        assertFalse(fitted.isEmpty());
        assertNotEquals("tool", fitted.get(0).role);
    }

    @Test
    public void assistantToolCallStaysWithItsResults() {
        List<AgentMessage> messages = new ArrayList<>();
        messages.add(AgentMessage.user("old"));
        AgentMessage call = AgentMessage.assistant("");
        call.addToolCall(new AgentMessage.ToolCall("c1", AgentTools.LIST_FILES, "{}"));
        messages.add(call);
        messages.add(AgentMessage.toolResult("c1", AgentTools.LIST_FILES, "file\n", false));
        messages.add(AgentMessage.user("new"));

        List<AgentMessage> fitted = AgentContext.fit(messages, 25);
        boolean hasCall = false;
        boolean hasResult = false;
        for (AgentMessage m : fitted) {
            if (m.isAssistant() && m.hasToolCalls()) hasCall = true;
            if (m.isTool()) hasResult = true;
        }
        assertTrue(!hasResult || hasCall);
    }

    @Test
    public void alwaysKeepsAtLeastTheNewestMessage() {
        List<AgentMessage> messages = new ArrayList<>();
        messages.add(AgentMessage.user(repeat("x", 4000)));
        List<AgentMessage> fitted = AgentContext.fit(messages, 5);
        assertEquals(1, fitted.size());
    }

    @Test
    public void emptyInputStaysEmpty() {
        assertTrue(AgentContext.fit(new ArrayList<>(), 100).isEmpty());
    }

    @Test
    public void budgetReservesSystemAndReply() {
        assertEquals(1024, AgentContext.historyBudget(1000, 2000, 100));
        int budget = AgentContext.historyBudget(128_000, 1500, 4096);
        assertTrue(budget > 100_000 && budget < 128_000);
    }
}
