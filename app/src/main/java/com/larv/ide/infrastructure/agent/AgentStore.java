package com.larv.ide.infrastructure.agent;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Persists agent sessions and undo snapshots under the app's private storage.
 *
 * <pre>
 * files/agent/sessions/&lt;id&gt;.json
 * files/agent/undo/&lt;sessionId&gt;/&lt;undoId&gt;
 * </pre>
 */
public final class AgentStore {

    private static final Gson GSON = new GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create();

    private final File rootDir;
    private final File sessionsDir;

    public AgentStore(File rootDir) {
        this.rootDir = rootDir;
        this.sessionsDir = new File(rootDir, "sessions");
        if (!sessionsDir.exists()) sessionsDir.mkdirs();
    }

    public static AgentStore forApp(android.content.Context context) {
        return new AgentStore(new File(context.getFilesDir(), "agent"));
    }

    public String newSessionId() {
        return UUID.randomUUID().toString();
    }

    public File undoDir(String sessionId) {
        File dir = new File(new File(rootDir, "undo"), sessionId);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public List<AgentSession> list() {
        List<AgentSession> out = new ArrayList<>();
        File[] files = sessionsDir.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null) return out;
        for (File f : files) {
            AgentSession s = read(f);
            if (s != null) out.add(s);
        }
        Collections.sort(out, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return out;
    }

    public AgentSession load(String id) {
        if (id == null || id.isEmpty()) return null;
        File f = new File(sessionsDir, id + ".json");
        return f.isFile() ? read(f) : null;
    }

    public void save(AgentSession session) {
        if (session == null || session.id == null) return;
        session.updatedAt = System.currentTimeMillis();
        session.maybeTitleFromFirstMessage();
        File target = new File(sessionsDir, session.id + ".json");
        File tmp = new File(sessionsDir, session.id + ".json.tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp),
                StandardCharsets.UTF_8)) {
            GSON.toJson(session, w);
        } catch (Exception e) {
            return;
        }
        if (target.exists() && !target.delete()) return;
        if (!tmp.renameTo(target)) {
            // Fall back to a direct copy when rename fails on odd filesystems.
            try (FileInputStream in = new FileInputStream(tmp);
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } catch (Exception ignored) {
            }
            tmp.delete();
        }
    }

    public void delete(String id) {
        if (id == null) return;
        new File(sessionsDir, id + ".json").delete();
        deleteRecursive(new File(new File(rootDir, "undo"), id));
    }

    public void deleteAll() {
        File[] files = sessionsDir.listFiles();
        if (files != null) {
            for (File f : files) f.delete();
        }
        deleteRecursive(new File(rootDir, "undo"));
    }

    private AgentSession read(File file) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            AgentSession s = GSON.fromJson(r, AgentSession.class);
            if (s != null && s.messages == null) s.messages = new ArrayList<>();
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursive(c);
            }
        }
        f.delete();
    }
}
