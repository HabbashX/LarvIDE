package com.larv.ide.infrastructure.agent;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AgentStoreTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void saveLoadListDelete() throws Exception {
        AgentStore store = new AgentStore(tmp.newFolder("agent"));
        AgentSession session = new AgentSession(store.newSessionId(), "/project/demo");
        session.messages.add(AgentMessage.user("hello agent"));
        AgentMessage call = AgentMessage.assistant("checking");
        call.addToolCall(new AgentMessage.ToolCall("c1", AgentTools.READ_FILE,
            "{\"path\":\"Main.java\"}"));
        session.messages.add(call);
        session.messages.add(AgentMessage.toolResult("c1", AgentTools.READ_FILE,
            "1| class Main {}", false));
        session.promptTokens = 120;
        session.completionTokens = 40;

        store.save(session);

        AgentSession loaded = store.load(session.id);
        assertNotNull(loaded);
        assertEquals(3, loaded.messages.size());
        assertEquals("hello agent", loaded.messages.get(0).content);
        assertEquals("hello agent", loaded.title);
        assertEquals(120, loaded.promptTokens);
        assertEquals("c1", loaded.messages.get(2).toolCallId);
        assertEquals(1, store.list().size());

        store.delete(session.id);
        assertNull(store.load(session.id));
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void listSortsByMostRecent() throws Exception {
        AgentStore store = new AgentStore(tmp.newFolder("agent"));
        AgentSession older = new AgentSession(store.newSessionId(), "/p");
        older.messages.add(AgentMessage.user("older"));
        store.save(older);
        Thread.sleep(5);
        AgentSession newer = new AgentSession(store.newSessionId(), "/p");
        newer.messages.add(AgentMessage.user("newer"));
        store.save(newer);

        assertEquals("newer", store.list().get(0).title);
    }

    @Test
    public void undoDirIsPerSession() throws Exception {
        AgentStore store = new AgentStore(tmp.newFolder("agent"));
        File a = store.undoDir("session-a");
        File b = store.undoDir("session-b");
        assertTrue(a.isDirectory());
        assertTrue(b.isDirectory());
        assertTrue(!a.getAbsolutePath().equals(b.getAbsolutePath()));
    }
}
