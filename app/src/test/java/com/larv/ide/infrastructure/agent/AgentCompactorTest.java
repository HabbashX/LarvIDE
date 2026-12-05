package com.larv.ide.infrastructure.agent;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AgentCompactorTest {

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }

    @Test
    public void digestKeepsAsksFilesAndLastAnswer() {
        List<AgentMessage> dropped = new ArrayList<>();
        dropped.add(AgentMessage.user("Create a calculator in Main.java"));
        AgentMessage call = AgentMessage.assistant("Writing it now");
        call.addToolCall(new AgentMessage.ToolCall("c1", AgentTools.WRITE_FILE,
            "{\"path\":\"Main.java\",\"content\":\"class Main {}\"}"));
        dropped.add(call);
        dropped.add(AgentMessage.toolResult("c1", AgentTools.WRITE_FILE,
            "{\"ok\":true}", false));
        dropped.add(AgentMessage.assistant("Done, the calculator works."));

        String digest = AgentCompactor.digest(dropped, null);
        assertTrue(digest.contains("User: Create a calculator"));
        assertTrue(digest.contains("Files edited: Main.java"));
        assertTrue(digest.contains("Last answer: Done, the calculator works."));
        assertTrue(digest.startsWith("[Earlier turns, compressed]"));
    }

    @Test
    public void mergesWithPreviousSummaryWithoutRepeatingTheHeader() {
        String first = AgentCompactor.digest(
            List.of(AgentMessage.user("first ask")), null);
        String second = AgentCompactor.digest(
            List.of(AgentMessage.user("second ask")), first);
        assertTrue(second.contains("first ask"));
        assertTrue(second.contains("second ask"));
        int firstHeader = second.indexOf("[Earlier turns, compressed]");
        int secondHeader = second.indexOf("[Earlier turns, compressed]", firstHeader + 1);
        assertEquals(-1, secondHeader);
    }

    @Test
    public void digestIsCapped() {
        List<AgentMessage> dropped = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            dropped.add(AgentMessage.user("ask " + i + " " + repeat("x", 500)));
            dropped.add(AgentMessage.assistant(repeat("answer ", 300)));
        }
        String digest = AgentCompactor.digest(dropped, repeat("old summary ", 500));
        assertTrue(digest.length() <= AgentCompactor.MAX_SUMMARY_CHARS);
        assertTrue(digest.startsWith("\u2026"));
    }

    @Test
    public void emptyInputProducesJustTheHeader() {
        String digest = AgentCompactor.digest(new ArrayList<>(), null);
        assertTrue(digest.startsWith("[Earlier turns, compressed]"));
    }

    @Test
    public void fitStartIndexMatchesFit() {
        List<AgentMessage> messages = new ArrayList<>();
        messages.add(AgentMessage.user(repeat("old ", 300)));
        messages.add(AgentMessage.assistant(repeat("answer ", 300)));
        messages.add(AgentMessage.user("new question"));
        int start = AgentContext.fitStartIndex(messages, 40);
        assertEquals(AgentContext.fit(messages, 40),
            new ArrayList<>(messages.subList(start, messages.size())));
        assertTrue(start > 0);
    }
}
