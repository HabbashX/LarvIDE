package com.larv.ide.infrastructure.analysis;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.larv.ide.infrastructure.completion.CompletionItem;
import com.larv.ide.infrastructure.model.Diagnostic;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Optional, opt-in LSP client. Disabled unless the user explicitly accepts the
 * RAM warning in Settings. Only diagnostics are consumed — no completion or
 * refactoring — so it stays small and never blocks the editor.
 */
public final class LanguageServerManager {

    private static final String TAG = "LangServer";
    private static final String PREFIX = "lsp.";

    public static final String[] LANGS = {"java", "python", "cpp", "typescript"};
    public static final String[] LANGUAGE_IDS = {"java", "python", "cpp", "typescript"};
    public static final String[] DEFAULT_COMMANDS = {
        "jdtls",
        "pylsp",
        "clangd",
        "typescript-language-server --stdio"
    };
    public static final String[] PACKAGES = {
        "Eclipse JDT Language Server — manual install (not packaged by Termux)",
        "python-lsp-server — install from Language toolchains (pip)",
        "clang — bundles clangd",
        "typescript-language-server — install from Language toolchains (npm)"
    };
    public static final String[] TITLES = {"Java", "Python", "C/C++", "TypeScript / JavaScript"};

    public interface DiagnosticsCallback {
        void onDiagnostics(String file, List<Diagnostic> diagnostics);
    }

    /** Optional lifecycle listener used to surface server state in the UI. */
    public interface StatusCallback {
        void onStatus(String lang, String state, String detail);
    }

    public interface CompletionCallback {
        void onCompletions(List<CompletionItem> items);
    }

    public static final String STATE_STARTING = "starting";
    public static final String STATE_READY = "ready";
    public static final String STATE_FAILED = "failed";
    public static final String STATE_STOPPED = "stopped";

    private final Context context;
    private final EmbeddedLinuxBackend backend;
    private final Gson gson = new Gson();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final android.os.Handler timeoutHandler =
        new android.os.Handler(android.os.Looper.getMainLooper());
    private final Map<String, Server> servers = new HashMap<>();
    private final Map<Integer, CompletionCallback> pendingCompletions =
        new HashMap<>();
    private DiagnosticsCallback callback;
    private StatusCallback statusCallback;
    private SharedPreferences prefs;
    private String rootPath;

    public LanguageServerManager(Context context, EmbeddedLinuxBackend backend) {
        this.context = context.getApplicationContext();
        this.backend = backend;
    }

    public void configure(SharedPreferences prefs, String rootPath) {
        this.prefs = prefs;
        this.rootPath = rootPath;
    }

    public void setDiagnosticsCallback(DiagnosticsCallback callback) {
        this.callback = callback;
    }

    public void setStatusCallback(StatusCallback callback) {
        this.statusCallback = callback;
    }

    private void notifyStatus(Server server, String state, String detail) {
        if (statusCallback != null) {
            statusCallback.onStatus(server != null ? server.lang : "", state, detail);
        }
    }

    public static boolean warningAccepted(SharedPreferences prefs) {
        return prefs.getBoolean(PREFIX + "warningAccepted", false);
    }

    public static boolean isEnabled(SharedPreferences prefs, String lang) {
        return warningAccepted(prefs) && prefs.getBoolean(PREFIX + lang + ".enabled", false);
    }

    public static String commandFor(SharedPreferences prefs, String lang) {
        String fallback = DEFAULT_COMMANDS[indexOf(lang)];
        return prefs.getString(PREFIX + lang + ".command", fallback);
    }

    private static int indexOf(String lang) {
        for (int i = 0; i < LANGS.length; i++) {
            if (LANGS[i].equals(lang)) return i;
        }
        return 0;
    }

    /** Stop servers whose language was disabled, start newly enabled ones. */
    public void sync() {
        if (prefs == null || rootPath == null) return;
        for (String lang : LANGS) {
            boolean enabled = isEnabled(prefs, lang);
            Server server = servers.get(lang);
            if (!enabled) {
                if (server != null) {
                    stop(lang);
                }
            } else if (server == null || !server.running) {
                start(lang);
            }
        }
    }

    private void start(String lang) {
        final Server server = new Server(lang);
        servers.put(lang, server);
        notifyStatus(server, STATE_STARTING, "Launching " + lang + " language server");
        executor.execute(() -> {
            try {
                String command = commandFor(prefs, lang);
                String[] argv = command.trim().split("\\s+");
                Process proc = backend.openLanguageServerProcess(
                    java.util.Arrays.asList(argv), rootPath);
                server.attach(proc);
                drainStderr(proc);
                JsonObject init = new JsonObject();
                init.addProperty("jsonrpc", "2.0");
                int initId = server.nextId();
                server.initializeId = initId;
                init.addProperty("id", initId);
                init.addProperty("method", "initialize");
                JsonObject params = new JsonObject();
                String uri = fileUri(new File(rootPath));
                params.addProperty("processId", android.os.Process.myPid());
                params.addProperty("rootUri", uri);
                params.addProperty("rootPath", rootPath);
                params.add("clientInfo", clientInfo());
                params.add("capabilities", clientCapabilities());
                JsonArray folders = new JsonArray();
                JsonObject folder = new JsonObject();
                folder.addProperty("uri", uri);
                folder.addProperty("name", "project");
                folders.add(folder);
                params.add("workspaceFolders", folders);
                init.add("params", params);
                server.send(init);
                // The reader must not occupy the shared executor: open/change
                // requests are queued on that same executor.
                Thread reader = new Thread(server::readLoop, "lsp-read-" + lang);
                reader.setDaemon(true);
                reader.start();
            } catch (Exception e) {
                Log.w(TAG, "Failed to start " + lang + " language server", e);
                server.running = false;
                server.ready = false;
                notifyStatus(server, STATE_FAILED, String.valueOf(e.getMessage()));
                notifyStartFailure(lang, e.getMessage());
            }
        });
    }

    private static JsonObject clientInfo() {
        JsonObject info = new JsonObject();
        info.addProperty("name", "Larv Code");
        info.addProperty("version", "1.1");
        return info;
    }

    /**
     * Capabilities we actually consume. Advertising completion/hover/definition
     * here is what makes servers send richer data; the client-side handlers for
     * those requests can be added incrementally without restarting servers.
     */
    private static JsonObject clientCapabilities() {
        JsonObject caps = new JsonObject();
        JsonObject workspace = new JsonObject();
        workspace.addProperty("applyEdit", false);
        workspace.add("workspaceFolders", new JsonObject());
        workspace.addProperty("configuration", true);
        caps.add("workspace", workspace);

        JsonObject textDocument = new JsonObject();
        JsonObject sync = new JsonObject();
        sync.addProperty("dynamicRegistration", false);
        sync.addProperty("willSave", false);
        sync.addProperty("didSave", true);
        textDocument.add("synchronization", sync);

        JsonObject publish = new JsonObject();
        publish.addProperty("relatedInformation", true);
        textDocument.add("publishDiagnostics", publish);

        JsonObject completion = new JsonObject();
        completion.addProperty("dynamicRegistration", false);
        JsonObject item = new JsonObject();
        item.addProperty("snippetSupport", true);
        item.addProperty("documentationFormat", "markdown");
        completion.add("completionItem", item);
        JsonObject context = new JsonObject();
        context.addProperty("includeKind", true);
        completion.add("completionItemKind", context);
        textDocument.add("completion", completion);

        JsonObject hover = new JsonObject();
        hover.addProperty("dynamicRegistration", false);
        hover.addProperty("contentFormat", "markdown");
        textDocument.add("hover", hover);

        JsonObject definition = new JsonObject();
        definition.addProperty("dynamicRegistration", false);
        definition.addProperty("linkSupport", false);
        textDocument.add("definition", definition);

        caps.add("textDocument", textDocument);
        return caps;
    }

    /** Send didOpen for the active file, closing the previous one if needed. */
    public void open(String lang, String file, String content) {
        Server server = servers.get(lang);
        if (server == null || !server.running) return;
        executor.execute(() -> {
            String uri = fileUri(new File(file));
            if (server.activeUri != null && !server.activeUri.equals(uri)) {
                sendNotification(server, "textDocument/didClose", closeParams(server.activeUri));
            }
            server.activeUri = uri;
            server.versions.put(uri, 1);
            JsonObject textDocument = new JsonObject();
            textDocument.addProperty("uri", uri);
            textDocument.addProperty("languageId", LANGUAGE_IDS[indexOf(lang)]);
            textDocument.addProperty("version", 1);
            textDocument.addProperty("text", content == null ? "" : content);
            JsonObject params = new JsonObject();
            params.add("textDocument", textDocument);
            sendNotification(server, "textDocument/didOpen", params);
        });
    }

    public void change(String lang, String file, String content) {
        Server server = servers.get(lang);
        if (server == null || !server.running) return;
        executor.execute(() -> {
            String uri = fileUri(new File(file));
            if (!uri.equals(server.activeUri)) return;
            int version = server.version(uri) + 1;
            server.versions.put(uri, version);
            JsonObject doc = new JsonObject();
            doc.addProperty("uri", uri);
            doc.addProperty("version", version);
            JsonArray changes = new JsonArray();
            JsonObject change = new JsonObject();
            change.addProperty("text", content == null ? "" : content);
            changes.add(change);
            doc.add("contentChanges", changes);
            JsonObject params = new JsonObject();
            params.add("textDocument", doc);
            sendNotification(server, "textDocument/didChange", params);
        });
    }

    /**
     * Ask an already-running server for completions. The callback always runs:
     * either with the server's items or an empty list on timeout/failure.
     */
    public void requestCompletions(String lang, String file, int line, int column,
                                   CompletionCallback callback) {
        Server server = servers.get(lang);
        if (server == null || !server.ready) {
            callback.onCompletions(Collections.emptyList());
            return;
        }
        final int id = server.nextId();
        synchronized (pendingCompletions) {
            pendingCompletions.put(id, callback);
        }
        timeoutHandler.postDelayed(() -> {
            CompletionCallback pending;
            synchronized (pendingCompletions) {
                pending = pendingCompletions.remove(id);
            }
            if (pending != null) pending.onCompletions(Collections.emptyList());
        }, 1200);

        executor.execute(() -> {
            JsonObject position = new JsonObject();
            position.addProperty("line", Math.max(0, line - 1));
            position.addProperty("character", Math.max(0, column - 1));
            JsonObject doc = new JsonObject();
            doc.addProperty("uri", fileUri(new File(file)));
            JsonObject context = new JsonObject();
            context.addProperty("triggerKind", 1);
            JsonObject params = new JsonObject();
            params.add("textDocument", doc);
            params.add("position", position);
            params.add("context", context);

            JsonObject request = new JsonObject();
            request.addProperty("jsonrpc", "2.0");
            request.addProperty("id", id);
            request.addProperty("method", "textDocument/completion");
            request.add("params", params);
            server.send(request);
        });
    }

    private void deliverCompletions(int id, JsonElement result) {
        CompletionCallback callback;
        synchronized (pendingCompletions) {
            callback = pendingCompletions.remove(id);
        }
        if (callback == null) return;
        List<CompletionItem> items = new ArrayList<>();
        JsonArray array = null;
        if (result != null && result.isJsonObject()) {
            JsonObject list = result.getAsJsonObject();
            if (list.has("items")) array = list.getAsJsonArray("items");
        } else if (result != null && result.isJsonArray()) {
            array = result.getAsJsonArray();
        }
        if (array != null) {
            for (int i = 0; i < array.size() && items.size() < 120; i++) {
                try {
                    JsonObject item = array.get(i).getAsJsonObject();
                    String label = item.has("label") ? item.get("label").getAsString() : "";
                    if (label.isEmpty()) continue;
                    CompletionItem out = new CompletionItem(label, kindFromLsp(
                        item.has("kind") ? item.get("kind").getAsInt() : 0));
                    if (item.has("detail") && !item.get("detail").isJsonNull()) {
                        out.setDetail(item.get("detail").getAsString());
                    }
                    if (item.has("documentation")) {
                        JsonElement doc = item.get("documentation");
                        if (doc.isJsonPrimitive()) {
                            out.setDocumentation(doc.getAsString());
                        } else if (doc.isJsonObject()
                                && doc.getAsJsonObject().has("value")) {
                            out.setDocumentation(
                                doc.getAsJsonObject().get("value").getAsString());
                        }
                    }
                    if (item.has("insertText") && !item.get("insertText").isJsonNull()) {
                        out.setInsertText(item.get("insertText").getAsString());
                    } else if (item.has("textEdit") && item.get("textEdit").isJsonObject()) {
                        JsonObject edit = item.getAsJsonObject("textEdit");
                        if (edit.has("newText") && !edit.get("newText").isJsonNull()) {
                            out.setInsertText(edit.get("newText").getAsString());
                        }
                    }
                    if (item.has("filterText") && !item.get("filterText").isJsonNull()) {
                        out.setFilterText(item.get("filterText").getAsString());
                    }
                    out.setSortPriority(-1); // server-ranked results first
                    items.add(out);
                } catch (Exception ignored) {
                }
            }
        }
        callback.onCompletions(items);
    }

    private static CompletionItem.Kind kindFromLsp(int kind) {
        switch (kind) {
            case 2: case 3: case 4: return CompletionItem.Kind.METHOD;
            case 5: case 10: case 21: return CompletionItem.Kind.FIELD;
            case 6: return CompletionItem.Kind.LOCAL_VARIABLE;
            case 7: case 22: return CompletionItem.Kind.CLASS;
            case 8: return CompletionItem.Kind.INTERFACE;
            case 13: return CompletionItem.Kind.ENUM;
            case 14: return CompletionItem.Kind.KEYWORD;
            case 15: return CompletionItem.Kind.SNIPPET;
            case 9: return CompletionItem.Kind.PACKAGE;
            default: return CompletionItem.Kind.FIELD;
        }
    }

    private static JsonObject closeParams(String uri) {
        JsonObject doc = new JsonObject();
        doc.addProperty("uri", uri);
        JsonObject params = new JsonObject();
        params.add("textDocument", doc);
        return params;
    }

    private void sendNotification(Server server, String method, JsonObject params) {
        JsonObject msg = new JsonObject();
        msg.addProperty("jsonrpc", "2.0");
        msg.addProperty("method", method);
        msg.add("params", params);
        if ("initialized".equals(method) || "exit".equals(method)) {
            server.send(msg);
        } else {
            server.sendOrQueue(msg);
        }
    }

    private void drainStderr(Process proc) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[2048];
            try (InputStream in = proc.getErrorStream()) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    Log.d(TAG, "stderr: " + new String(buf, 0, n, StandardCharsets.UTF_8).trim());
                }
            } catch (Exception ignored) {
            }
        }, "lsp-stderr");
        t.setDaemon(true);
        t.start();
    }

    private void notifyStartFailure(String lang, String message) {
        if (callback == null) return;
        notifyStatus(servers.get(lang), STATE_FAILED, String.valueOf(message));
        String text = "Language server '" + lang + "' could not start. "
            + "Install '" + PACKAGES[indexOf(lang)] + "' first."
            + (message == null ? "" : " (" + message + ")");
        Diagnostic d = new Diagnostic(lang + ".lsp", 1, 1, text, Diagnostic.Severity.WARNING);
        callback.onDiagnostics(lang + ".lsp", Collections.singletonList(d));
    }

    public void stop(String lang) {
        Server server = servers.remove(lang);
        if (server != null) server.shutdown();
    }

    public void stopAll() {
        for (String lang : new ArrayList<>(servers.keySet())) stop(lang);
    }

    private static String fileUri(File file) {
        return file.toURI().toString();
    }

    private static void writeFrame(OutputStream out, String json) throws Exception {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        byte[] header = ("Content-Length: " + bytes.length + "\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII);
        out.write(header);
        out.write(bytes);
        out.flush();
    }

    private final class Server {
        final String lang;
        Process process;
        OutputStream stdin;
        DataInputStream stdout;
        volatile boolean running;
        volatile boolean ready;
        int initializeId = -1;
        String activeUri;
        final Map<String, Integer> versions = new HashMap<>();
        final AtomicInteger ids = new AtomicInteger(1);
        final Deque<JsonObject> queued = new ArrayDeque<>();

        Server(String lang) {
            this.lang = lang;
        }

        int nextId() {
            return ids.getAndIncrement();
        }

        void attach(Process proc) throws Exception {
            process = proc;
            stdin = new BufferedOutputStream(proc.getOutputStream());
            stdout = new DataInputStream(proc.getInputStream());
            running = true;
        }

        synchronized void send(JsonObject message) {
            try {
                writeFrame(stdin, gson.toJson(message));
            } catch (Exception e) {
                Log.w(TAG, "send failed for " + lang, e);
                running = false;
            }
        }

        /** Notifications wait for the initialize/initialized handshake. */
        synchronized void sendOrQueue(JsonObject message) {
            if (ready) {
                send(message);
            } else {
                queued.addLast(message);
            }
        }

        synchronized void flushQueued() {
            ready = true;
            while (!queued.isEmpty()) send(queued.removeFirst());
        }

        int version(String uri) {
            Integer v = versions.get(uri);
            return v == null ? 0 : v;
        }

        void readLoop() {
            try {
                String line;
                while (running && (line = stdout.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    if (!line.toLowerCase().startsWith("content-length:")) continue;
                    int length = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
                    // Skip remaining headers.
                    while ((line = stdout.readLine()) != null && !line.isEmpty()) { }
                    byte[] body = new byte[length];
                    stdout.readFully(body);
                    handle(new String(body, StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                if (running) Log.w(TAG, "LSP read ended for " + lang, e);
            } finally {
                running = false;
                ready = false;
                notifyStatus(this, STATE_STOPPED, "Language server stopped");
            }
        }

        private void handle(String json) {
            try {
                JsonObject obj = gson.fromJson(json, JsonObject.class);
                if (obj == null) return;

                // Response to one of our requests (initialize, completion, ...).
                if (obj.has("id") && (obj.has("result") || obj.has("error"))) {
                    int id = obj.get("id").getAsInt();
                    boolean completion;
                    synchronized (pendingCompletions) {
                        completion = pendingCompletions.containsKey(id);
                    }
                    if (completion) {
                        deliverCompletions(id,
                            obj.has("result") ? obj.get("result") : null);
                        return;
                    }
                    if (id == initializeId) {
                        if (obj.has("error")) {
                            String detail = obj.get("error").toString();
                            notifyStatus(this, STATE_FAILED, detail);
                            notifyStartFailure(lang, detail);
                            shutdown();
                            return;
                        }
                        sendNotification(this, "initialized", new JsonObject());
                        flushQueued();
                        notifyStatus(this, STATE_READY, "Language server ready");
                    }
                    return;
                }

                // Server -> client request: answer so the server never blocks.
                if (obj.has("method") && obj.has("id")) {
                    respondToServerRequest(obj);
                    return;
                }

                String method = obj.has("method") ? obj.get("method").getAsString() : "";
                if (!"textDocument/publishDiagnostics".equals(method) || !obj.has("params")) return;
                JsonObject params = obj.getAsJsonObject("params");
                String uri = params.has("uri") ? params.get("uri").getAsString() : "";
                JsonArray diagnostics = params.getAsJsonArray("diagnostics");
                List<Diagnostic> result = new ArrayList<>();
                if (diagnostics != null) {
                    for (int i = 0; i < diagnostics.size() && i < 200; i++) {
                        JsonObject d = diagnostics.get(i).getAsJsonObject();
                        int line = 1;
                        int column = 1;
                        if (d.has("range")) {
                            JsonObject range = d.getAsJsonObject("range");
                            JsonObject start = range.getAsJsonObject("start");
                            if (start != null) {
                                line = start.has("line") ? start.get("line").getAsInt() + 1 : 1;
                                column = start.has("character")
                                    ? start.get("character").getAsInt() + 1 : 1;
                            }
                        }
                        String message = d.has("message") ? d.get("message").getAsString() : "Problem";
                        int severity = d.has("severity") ? d.get("severity").getAsInt() : 1;
                        Diagnostic.Severity sev = severity == 1 ? Diagnostic.Severity.ERROR
                            : severity == 2 ? Diagnostic.Severity.WARNING
                            : Diagnostic.Severity.INFO;
                        String path = pathOf(uri);
                        result.add(new Diagnostic(path, line, column, message, sev));
                    }
                }
                if (callback != null) callback.onDiagnostics(pathOf(uri), result);
            } catch (Exception e) {
                Log.w(TAG, "bad LSP message for " + lang, e);
            }
        }

        /** Minimal handler for the handful of client requests servers send. */
        private void respondToServerRequest(JsonObject request) {
            String method = request.has("method") ? request.get("method").getAsString() : "";
            JsonObject response = new JsonObject();
            response.addProperty("jsonrpc", "2.0");
            response.add("id", request.get("id"));
            if ("workspace/configuration".equals(method)) {
                // Return one null per requested item; servers fall back to defaults.
                JsonArray items = new JsonArray();
                JsonObject params = request.has("params") ? request.getAsJsonObject("params") : null;
                int count = params != null && params.has("items")
                    ? params.getAsJsonArray("items").size() : 0;
                for (int i = 0; i < count; i++) items.add(com.google.gson.JsonNull.INSTANCE);
                response.add("result", items);
            } else {
                response.add("result", com.google.gson.JsonNull.INSTANCE);
            }
            send(response);
        }

        private String pathOf(String uri) {
            try {
                return uri.startsWith("file://") ? new java.net.URI(uri).getPath() : uri;
            } catch (Exception e) {
                return uri;
            }
        }

        void shutdown() {
            running = false;
            ready = false;
            queued.clear();
            try {
                JsonObject shutdown = new JsonObject();
                shutdown.addProperty("jsonrpc", "2.0");
                shutdown.addProperty("id", nextId());
                shutdown.addProperty("method", "shutdown");
                send(shutdown);
                JsonObject exit = new JsonObject();
                exit.addProperty("jsonrpc", "2.0");
                exit.addProperty("method", "exit");
                send(exit);
                if (stdin != null) stdin.close();
            } catch (Exception ignored) {
            }
            if (process != null) process.destroy();
            notifyStatus(this, STATE_STOPPED, "Language server stopped");
        }
    }
}
