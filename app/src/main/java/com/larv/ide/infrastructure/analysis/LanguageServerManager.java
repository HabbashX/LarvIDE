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
import com.larv.ide.infrastructure.run.backend.ExecRequest;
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

    /** Provider ids, derived from the {@link LspProvider} matrix. */
    public static final String[] LANGS;
    public static final String[] LANGUAGE_IDS;
    public static final String[] DEFAULT_COMMANDS;
    public static final String[] PACKAGES;
    public static final String[] TITLES;
    /** Browser-safe file mapping for the editor's language id. */
    public static final String[] HEAVY;

    static {
        java.util.List<LspProvider> providers = LspProvider.all();
        int n = providers.size();
        LANGS = new String[n];
        LANGUAGE_IDS = new String[n];
        DEFAULT_COMMANDS = new String[n];
        PACKAGES = new String[n];
        TITLES = new String[n];
        HEAVY = new String[n];
        for (int i = 0; i < n; i++) {
            LspProvider p = providers.get(i);
            LANGS[i] = p.id;
            LANGUAGE_IDS[i] = p.languageId;
            DEFAULT_COMMANDS[i] = p.command;
            PACKAGES[i] = p.installHint;
            TITLES[i] = p.title;
            HEAVY[i] = p.heavy ? "heavy" : "light";
        }
    }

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
    /** Per project allowlist from larv_config/config.larvey, null when absent. */
    private java.util.Set<String> projectServers;
    /** Per project cap of concurrently running servers, 0 means unlimited. */
    private int maxServers;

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
        String lang = server != null ? server.lang : "?";
        if (statusCallback != null) {
            statusCallback.onStatus(server != null ? server.lang : "", state, detail);
        }
        // Mirrored to logcat and the persistent log (Settings → Logs) so a
        // server that will not start can be diagnosed after the fact.
        Log.i(TAG, lang + " " + state + ": " + detail);
        com.larv.ide.infrastructure.logging.AppLog.i("LangServer",
            lang + " " + state + ": " + detail);
    }

    public static boolean warningAccepted(SharedPreferences prefs) {
        return prefs.getBoolean(PREFIX + "warningAccepted", false);
    }

    public static boolean isEnabled(SharedPreferences prefs, String lang) {
        return warningAccepted(prefs) && prefs.getBoolean(PREFIX + lang + ".enabled", false);
    }

    public static String commandFor(SharedPreferences prefs, String lang) {
        int index = indexOf(lang);
        String fallback = index >= 0 ? DEFAULT_COMMANDS[index] : lang;
        return prefs.getString(PREFIX + lang + ".command", fallback);
    }

    private static int indexOf(String lang) {
        for (int i = 0; i < LANGS.length; i++) {
            if (LANGS[i].equals(lang)) return i;
        }
        return -1;
    }

    /**
     * Applies the project's LSP policy. A non-empty project allowlist wins
     * over the global Settings toggles, so one project never runs more servers
     * than it declared (critical on low-end devices). An empty allowlist means
     * "nothing pinned": the global toggles decide.
     */
    public void setProjectPolicy(java.util.Collection<String> servers, int maxServers) {
        this.projectServers = servers == null ? null
            : new java.util.HashSet<>(servers);
        this.maxServers = Math.max(0, maxServers);
    }

    /** Effective enablement: project allowlist first, then global settings. */
    public boolean isProjectEnabled(String lang) {
        if (lang == null) return false;
        if (projectServers != null && !projectServers.isEmpty()) {
            return projectServers.contains(lang);
        }
        return isEnabled(prefs, lang);
    }

    /** Read-only snapshot of one language server for the status panel. */
    public static final class Status {
        public final String lang;
        public final String title;
        public final String command;
        public final boolean running;
        public final boolean ready;

        Status(String lang, String title, String command, boolean running,
               boolean ready) {
            this.lang = lang;
            this.title = title;
            this.command = command;
            this.running = running;
            this.ready = ready;
        }

        public String stateLabel() {
            if (ready) return "Ready";
            if (running) return "Starting";
            return "Stopped";
        }
    }

    /**
     * Every server that is running or enabled for this project, sorted by
     * title. Enabled-but-not-started servers appear as {@code Stopped}, so the
     * status panel can answer "is it attached or not" even before a start.
     */
    public List<Status> statuses() {
        List<Status> out = new ArrayList<>();
        for (LspProvider provider : LspProvider.all()) {
            Server server;
            synchronized (servers) {
                server = servers.get(provider.id);
            }
            String command = prefs == null
                ? provider.command : commandFor(prefs, provider.id);
            if (server != null) {
                out.add(new Status(provider.id, provider.title, command,
                    server.running, server.ready));
                continue;
            }
            boolean enabled = projectServers != null && !projectServers.isEmpty()
                ? projectServers.contains(provider.id)
                : prefs != null && isEnabled(prefs, provider.id);
            if (enabled) {
                out.add(new Status(provider.id, provider.title, command, false, false));
            }
        }
        out.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
        return out;
    }

    /** Stops a server and starts it again on the next sync. */
    public void restart(String lang) {
        stop(lang);
        sync(lang);
    }

    /** Number of servers currently running (or starting). */
    private int runningCount() {
        int count = 0;
        for (Server server : servers.values()) {
            if (server.running || server.starting) count++;
        }
        return count;
    }

    /** Stop servers whose language was disabled, start newly enabled ones. */
    public void sync() {
        sync(null);
    }

    /**
     * Same as {@link #sync()} but starts {@code preferredLang} first, so the
     * server for the file the user is looking at wins a limited slot.
     */
    public void sync(String preferredLang) {
        if (prefs == null || rootPath == null) return;
        java.util.List<String> ordered = new java.util.ArrayList<>();
        if (preferredLang != null && indexOf(preferredLang) >= 0) ordered.add(preferredLang);
        for (String lang : LANGS) {
            if (!lang.equals(preferredLang)) ordered.add(lang);
        }
        for (String lang : ordered) {
            boolean enabled = isProjectEnabled(lang);
            Server server = servers.get(lang);
            if (!enabled) {
                if (server != null) {
                    stop(lang);
                }
            } else if (server == null || (!server.running && !server.starting)) {
                if (maxServers > 0 && runningCount() >= maxServers) continue;
                start(lang);
            }
        }
    }

    private void start(String lang) {
        if (!isProjectEnabled(lang)) return;
        if (maxServers > 0 && runningCount() >= maxServers) return;
        final Server server;
        synchronized (servers) {
            Server existing = servers.get(lang);
            // Never spawn a second process for a language that is already up
            // or still starting: two jdtls instances would fight over the
            // same workspace and one of them would fail.
            if (existing != null && (existing.running || existing.starting)) return;
            server = new Server(lang);
            server.starting = true;
            servers.put(lang, server);
        }
        notifyStatus(server, STATE_STARTING, "Launching " + lang + " language server");
        executor.execute(() -> {
            try {
                String command = commandFor(prefs, lang);
                String trimmed = command == null ? "" : command.trim();
                if (trimmed.isEmpty()) {
                    notifyStartFailure(lang, "No command configured");
                    return;
                }
                String[] argv = trimmed.split("\\s+");
                String executable = argv[0];
                if (!commandAvailable(executable, rootPath)) {
                    String hint = indexOf(lang) >= 0 ? PACKAGES[indexOf(lang)] : lang;
                    String message = "'" + executable + "' not found. "
                        + "Install '" + hint + "' first.";
                    notifyStartFailure(lang, message);
                    return;
                }
                Process proc = backend.openLanguageServerProcess(
                    java.util.Arrays.asList(argv), rootPath);
                server.attach(proc);
                drainStderr(proc, server);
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
            } finally {
                server.starting = false;
                if (!server.running) {
                    // Let the next sync retry instead of keeping a dead entry.
                    synchronized (servers) {
                        if (servers.get(lang) == server) servers.remove(lang);
                    }
                }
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

        JsonObject references = new JsonObject();
        references.addProperty("dynamicRegistration", false);
        textDocument.add("references", references);

        JsonObject documentSymbol = new JsonObject();
        documentSymbol.addProperty("dynamicRegistration", false);
        documentSymbol.addProperty("hierarchicalDocumentSymbolSupport", true);
        textDocument.add("documentSymbol", documentSymbol);

        JsonObject rename = new JsonObject();
        rename.addProperty("dynamicRegistration", false);
        rename.addProperty("prepareSupport", false);
        textDocument.add("rename", rename);
        // Quick fixes / refactorings (including simplification cleanups).
        JsonObject codeAction = new JsonObject();
        JsonObject literalSupport = new JsonObject();
        JsonObject kindSupport = new JsonObject();
        JsonArray kindValues = new JsonArray();
        kindValues.add("quickfix");
        kindValues.add("refactor");
        kindValues.add("source");
        kindSupport.add("valueSet", kindValues);
        literalSupport.add("codeActionKind", kindSupport);
        codeAction.add("codeActionLiteralSupport", literalSupport);
        textDocument.add("codeAction", codeAction);

        caps.add("textDocument", textDocument);
        return caps;
    }

    /**
     * Send didOpen for the active file, closing the previous one if needed.
     *
     * <p>Safe to call before the server is attached or ready: the latest file
     * and content are remembered and the didOpen is sent as soon as the
     * initialize handshake completes. Without this, a didOpen racing with the
     * server start was dropped and every later didChange was ignored because
     * no document was open on the server.</p>
     */
    public void open(String lang, String file, String content) {
        Server server = servers.get(lang);
        if (server == null) return;
        executor.execute(() -> {
            server.pendingFile = file;
            server.pendingContent = content;
            if (server.running && server.ready) openNow(server, lang, file, content);
        });
    }

    public void change(String lang, String file, String content) {
        Server server = servers.get(lang);
        if (server == null) return;
        executor.execute(() -> {
            server.pendingFile = file;
            server.pendingContent = content;
            // Not ready yet: the didOpen sent after the handshake carries the
            // newest content, so there is nothing to send now.
            if (!server.running || !server.ready) return;
            String uri = fileUri(new File(file));
            if (!uri.equals(server.activeUri)) {
                openNow(server, lang, file, content);
                return;
            }
            sendDidChange(server, uri, content);
        });
    }

    /** Tells a running server that a document was saved to disk. */
    public void save(String lang, String file) {
        Server server = servers.get(lang);
        if (server == null) return;
        executor.execute(() -> {
            if (!server.running || !server.ready) return;
            String uri = fileUri(new File(file));
            if (!uri.equals(server.activeUri)) return;
            JsonObject textDocument = new JsonObject();
            textDocument.addProperty("uri", uri);
            JsonObject params = new JsonObject();
            params.add("textDocument", textDocument);
            sendNotification(server, "textDocument/didSave", params);
        });
    }

    /** didOpen (or didChange when already open) for the active document. */
    private void openNow(Server server, String lang, String file, String content) {
        String uri = fileUri(new File(file));
        if (uri.equals(server.activeUri)) {
            sendDidChange(server, uri, content);
            return;
        }
        if (server.activeUri != null) {
            sendNotification(server, "textDocument/didClose", closeParams(server.activeUri));
            server.versions.remove(server.activeUri);
        }
        server.activeUri = uri;
        server.versions.put(uri, 1);
        JsonObject textDocument = new JsonObject();
        textDocument.addProperty("uri", uri);
        textDocument.addProperty("languageId", LspProvider.languageIdFor(lang));
        textDocument.addProperty("version", 1);
        textDocument.addProperty("text", content == null ? "" : content);
        JsonObject params = new JsonObject();
        params.add("textDocument", textDocument);
        sendNotification(server, "textDocument/didOpen", params);
        Log.d(TAG, lang + " didOpen " + uri);
    }

    private void sendDidChange(Server server, String uri, String content) {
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

    // ----------------------------------------------------------- navigation

    /** A 1-based location in a file. */
    public static final class Location {
        public final String file;
        public final int line;
        public final int column;

        public Location(String file, int line, int column) {
            this.file = file;
            this.line = Math.max(1, line);
            this.column = Math.max(1, column);
        }
    }

    /** A document symbol for the outline / go-to-symbol list. */
    public static final class Symbol {
        public final String name;
        public final int kind;
        public final int line;
        public final int column;
        public final String container;

        public Symbol(String name, int kind, int line, int column, String container) {
            this.name = name;
            this.kind = kind;
            this.line = Math.max(1, line);
            this.column = Math.max(1, column);
            this.container = container;
        }
    }

    /** One text replacement produced by rename. 1-based line/column. */
    public static final class TextEdit {
        public final String file;
        public final int startLine;
        public final int startColumn;
        public final int endLine;
        public final int endColumn;
        public final String newText;

        public TextEdit(String file, int startLine, int startColumn, int endLine,
                        int endColumn, String newText) {
            this.file = file;
            this.startLine = startLine;
            this.startColumn = startColumn;
            this.endLine = endLine;
            this.endColumn = endColumn;
            this.newText = newText;
        }
    }

    /** One quick fix or refactoring offered by a language server. */
    public static final class CodeAction {
        public final String title;
        public final String kind;
        /** Text edits to apply (empty for command-only actions). */
        public final List<TextEdit> edits;
        /** Optional server command (e.g. "java.apply.workspaceEdit"). */
        public final String command;
        public final JsonElement commandArguments;

        public CodeAction(String title, String kind, List<TextEdit> edits, String command,
                          JsonElement commandArguments) {
            this.title = title;
            this.kind = kind;
            this.edits = edits;
            this.command = command;
            this.commandArguments = commandArguments;
        }
    }

    public interface LocationsCallback { void onLocations(List<Location> locations); }
    public interface HoverCallback { void onHover(String text); }
    public interface SymbolsCallback { void onSymbols(List<Symbol> symbols); }
    public interface RenameCallback { void onEdits(List<TextEdit> edits, String error); }
    public interface CodeActionsCallback {
        void onCodeActions(List<CodeAction> actions, String error);
    }

    private interface ResponseHandler {
        void onResult(JsonElement result);
        void onError(String message);
    }

    private final Map<Integer, ResponseHandler> pendingRequests = new HashMap<>();

    public void requestDefinition(String lang, String file, int line, int column,
                                  LocationsCallback callback) {
        JsonObject params = positionParams(file, line, column);
        if (params == null) {
            callback.onLocations(Collections.emptyList());
            return;
        }
        request(lang, "textDocument/definition", params, locationsHandler(callback));
    }

    public void requestReferences(String lang, String file, int line, int column,
                                  LocationsCallback callback) {
        JsonObject params = positionParams(file, line, column);
        if (params == null) {
            callback.onLocations(Collections.emptyList());
            return;
        }
        JsonObject context = new JsonObject();
        context.addProperty("includeDeclaration", true);
        params.add("context", context);
        request(lang, "textDocument/references", params, locationsHandler(callback));
    }

    public void requestHover(String lang, String file, int line, int column,
                             HoverCallback callback) {
        JsonObject params = positionParams(file, line, column);
        if (params == null) {
            callback.onHover("");
            return;
        }
        request(lang, "textDocument/hover", params, new ResponseHandler() {
            @Override public void onResult(JsonElement result) {
                callback.onHover(parseHover(result));
            }
            @Override public void onError(String message) {
                callback.onHover("");
            }
        });
    }

    public void requestDocumentSymbols(String lang, String file, SymbolsCallback callback) {
        JsonObject doc = new JsonObject();
        doc.addProperty("uri", fileUri(new File(file)));
        JsonObject params = new JsonObject();
        params.add("textDocument", doc);
        request(lang, "textDocument/documentSymbol", params, new ResponseHandler() {
            @Override public void onResult(JsonElement result) {
                callback.onSymbols(parseSymbols(result, file));
            }
            @Override public void onError(String message) {
                callback.onSymbols(Collections.emptyList());
            }
        });
    }

    public void requestRename(String lang, String file, int line, int column, String newName,
                              RenameCallback callback) {
        JsonObject params = positionParams(file, line, column);
        if (params == null) {
            callback.onEdits(Collections.emptyList(), "No file");
            return;
        }
        params.addProperty("newName", newName);
        request(lang, "textDocument/rename", params, new ResponseHandler() {
            @Override public void onResult(JsonElement result) {
                callback.onEdits(parseWorkspaceEdit(result), null);
            }
            @Override public void onError(String message) {
                callback.onEdits(Collections.emptyList(), message);
            }
        });
    }

    /**
     * Ask for quick fixes / refactorings at a range. Simplicity cleanups
     * ("remove redundant condition", "collapse if", "use var", ...) come back
     * as code actions from the server, with the exact edits to apply.
     */
    public void requestCodeActions(String lang, String file, int startLine, int startColumn,
                                   int endLine, int endColumn,
                                   List<com.larv.ide.infrastructure.model.Diagnostic> diagnostics,
                                   CodeActionsCallback callback) {
        if (file == null) {
            callback.onCodeActions(Collections.emptyList(), "No file");
            return;
        }
        JsonObject params = new JsonObject();
        JsonObject doc = new JsonObject();
        doc.addProperty("uri", fileUri(new File(file)));
        params.add("textDocument", doc);
        params.add("range", range(startLine, startColumn, endLine, endColumn));
        JsonObject context = new JsonObject();
        JsonArray items = new JsonArray();
        if (diagnostics != null) {
            for (com.larv.ide.infrastructure.model.Diagnostic d : diagnostics) {
                if (d == null || d.getLine() <= 0) continue;
                JsonObject diagnostic = new JsonObject();
                diagnostic.add("range", range(d.getLine(), Math.max(1, d.getColumn()),
                    Math.max(d.getLine(), d.getEndLine()),
                    Math.max(1, d.getEndColumn())));
                diagnostic.addProperty("message",
                    d.getMessage() == null ? "" : d.getMessage());
                diagnostic.addProperty("severity", severityOf(d.getSeverity()));
                if (d.getCode() != null && !d.getCode().isEmpty()) {
                    diagnostic.addProperty("code", d.getCode());
                }
                items.add(diagnostic);
            }
        }
        context.add("diagnostics", items);
        params.add("context", context);
        request(lang, "textDocument/codeAction", params, new ResponseHandler() {
            @Override public void onResult(JsonElement result) {
                callback.onCodeActions(parseCodeActions(result), null);
            }
            @Override public void onError(String message) {
                callback.onCodeActions(Collections.emptyList(), message);
            }
        });
    }

    /** Run a server command (used by command-only code actions). */
    public void executeCommand(String lang, String command, JsonElement arguments) {
        JsonObject params = new JsonObject();
        params.addProperty("command", command);
        if (arguments != null && !arguments.isJsonNull()) {
            params.add("arguments", arguments);
        }
        send(lang, "workspace/executeCommand", params, new ResponseHandler() {
            @Override public void onResult(JsonElement result) { }
            @Override public void onError(String message) { }
        });
    }

    private static JsonObject range(int startLine, int startColumn, int endLine,
                                    int endColumn) {
        JsonObject start = new JsonObject();
        start.addProperty("line", Math.max(0, startLine - 1));
        start.addProperty("character", Math.max(0, startColumn - 1));
        JsonObject end = new JsonObject();
        end.addProperty("line", Math.max(0, endLine - 1));
        end.addProperty("character", Math.max(0, endColumn - 1));
        JsonObject range = new JsonObject();
        range.add("start", start);
        range.add("end", end);
        return range;
    }

    private static int severityOf(com.larv.ide.infrastructure.model.Diagnostic.Severity s) {
        if (s == null) return 2;
        switch (s) {
            case ERROR: return 1;
            case WARNING: case WEAK_WARNING: return 2;
            case INFO: default: return 3;
        }
    }

    private List<CodeAction> parseCodeActions(JsonElement result) {
        List<CodeAction> out = new ArrayList<>();
        if (result == null || !result.isJsonArray()) return out;
        for (JsonElement element : result.getAsJsonArray()) {
            if (out.size() >= 40) break;
            if (!element.isJsonObject()) continue;
            JsonObject obj = element.getAsJsonObject();
            String title = obj.has("title") && !obj.get("title").isJsonNull()
                ? obj.get("title").getAsString() : "";
            if (title.isEmpty()) continue;
            String kind = obj.has("kind") && !obj.get("kind").isJsonNull()
                ? obj.get("kind").getAsString() : "";
            List<TextEdit> edits = Collections.emptyList();
            if (obj.has("edit") && obj.get("edit").isJsonObject()) {
                edits = parseWorkspaceEdit(obj.get("edit"));
            }
            String command = null;
            JsonElement arguments = null;
            if (obj.has("command") && obj.get("command").isJsonObject()) {
                JsonObject cmd = obj.getAsJsonObject("command");
                if (cmd.has("command") && !cmd.get("command").isJsonNull()) {
                    command = cmd.get("command").getAsString();
                }
                if (cmd.has("arguments")) arguments = cmd.get("arguments");
            }
            if (edits.isEmpty() && command == null) continue;
            out.add(new CodeAction(title, kind, edits, command, arguments));
        }
        return out;
    }

    private ResponseHandler locationsHandler(LocationsCallback callback) {
        return new ResponseHandler() {
            @Override public void onResult(JsonElement result) {
                callback.onLocations(parseLocations(result));
            }
            @Override public void onError(String message) {
                callback.onLocations(Collections.emptyList());
            }
        };
    }

    private JsonObject positionParams(String file, int line, int column) {
        if (file == null) return null;
        JsonObject position = new JsonObject();
        position.addProperty("line", Math.max(0, line - 1));
        position.addProperty("character", Math.max(0, column - 1));
        JsonObject doc = new JsonObject();
        doc.addProperty("uri", fileUri(new File(file)));
        JsonObject params = new JsonObject();
        params.add("textDocument", doc);
        params.add("position", position);
        return params;
    }

    private void request(String lang, String method, JsonObject params,
                         ResponseHandler handler) {
        send(lang, method, params, handler);
    }

    /**
     * Send a request to a ready server. On timeout or an unavailable server the
     * handler receives {@link ResponseHandler#onError}. Returns the request id.
     */
    private int send(String lang, String method, JsonObject params, ResponseHandler handler) {
        Server server = servers.get(lang);
        if (server == null || !server.ready) {
            handler.onError("Language server for " + lang + " is not running");
            return -1;
        }
        final int id = server.nextId();
        synchronized (pendingRequests) {
            pendingRequests.put(id, handler);
        }
        timeoutHandler.postDelayed(() -> {
            ResponseHandler pending;
            synchronized (pendingRequests) {
                pending = pendingRequests.remove(id);
            }
            if (pending != null) pending.onError("Request timed out");
        }, 2500);
        executor.execute(() -> {
            JsonObject request = new JsonObject();
            request.addProperty("jsonrpc", "2.0");
            request.addProperty("id", id);
            request.addProperty("method", method);
            request.add("params", params);
            server.send(request);
        });
        return id;
    }

    private void deliverResponse(int id, JsonElement result, String error) {
        ResponseHandler handler;
        synchronized (pendingRequests) {
            handler = pendingRequests.remove(id);
        }
        if (handler == null) return;
        if (error != null) handler.onError(error);
        else handler.onResult(result);
    }

    private List<Location> parseLocations(JsonElement result) {
        List<Location> out = new ArrayList<>();
        if (result == null || result.isJsonNull()) return out;
        if (result.isJsonArray()) {
            for (JsonElement element : result.getAsJsonArray()) {
                addLocation(out, element);
            }
        } else {
            addLocation(out, result);
        }
        return out;
    }

    private void addLocation(List<Location> out, JsonElement element) {
        if (element == null || !element.isJsonObject()) return;
        JsonObject obj = element.getAsJsonObject();
        String uri = obj.has("uri") ? obj.get("uri").getAsString()
            : obj.has("targetUri") ? obj.get("targetUri").getAsString() : null;
        JsonObject range = obj.has("range") && obj.get("range").isJsonObject()
            ? obj.getAsJsonObject("range")
            : obj.has("targetSelectionRange") && obj.get("targetSelectionRange").isJsonObject()
                ? obj.getAsJsonObject("targetSelectionRange") : null;
        if (uri == null || range == null) return;
        JsonObject start = range.has("start") ? range.getAsJsonObject("start") : null;
        if (start == null) return;
        out.add(new Location(pathOf(uri),
            start.has("line") ? start.get("line").getAsInt() + 1 : 1,
            start.has("character") ? start.get("character").getAsInt() + 1 : 1));
    }

    private String parseHover(JsonElement result) {
        if (result == null || !result.isJsonObject()) return "";
        JsonObject obj = result.getAsJsonObject();
        if (obj.has("contents")) return hoverText(obj.get("contents"));
        return "";
    }

    private String hoverText(JsonElement contents) {
        if (contents == null || contents.isJsonNull()) return "";
        if (contents.isJsonPrimitive()) return contents.getAsString();
        if (contents.isJsonArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonElement element : contents.getAsJsonArray()) {
                String text = hoverText(element);
                if (text.isEmpty()) continue;
                if (sb.length() > 0) sb.append("\n\n");
                sb.append(text);
                if (sb.length() > 4000) break;
            }
            return sb.toString();
        }
        JsonObject obj = contents.getAsJsonObject();
        if (obj.has("value")) return obj.get("value").getAsString();
        return "";
    }

    private List<Symbol> parseSymbols(JsonElement result, String file) {
        List<Symbol> out = new ArrayList<>();
        if (result == null || !result.isJsonArray()) return out;
        for (JsonElement element : result.getAsJsonArray()) {
            if (out.size() >= 300) break;
            if (!element.isJsonObject()) continue;
            JsonObject obj = element.getAsJsonObject();
            String name = obj.has("name") ? obj.get("name").getAsString() : "";
            int kind = obj.has("kind") ? obj.get("kind").getAsInt() : 0;
            String container = obj.has("containerName")
                ? obj.get("containerName").getAsString() : "";
            JsonObject range = obj.has("selectionRange") && obj.get("selectionRange").isJsonObject()
                ? obj.getAsJsonObject("selectionRange")
                : obj.has("location") && obj.get("location").isJsonObject()
                    ? obj.getAsJsonObject("location").getAsJsonObject("range")
                    : obj.has("range") ? obj.getAsJsonObject("range") : null;
            if (range != null && range.has("start")) {
                JsonObject start = range.getAsJsonObject("start");
                out.add(new Symbol(name, kind,
                    start.has("line") ? start.get("line").getAsInt() + 1 : 1,
                    start.has("character") ? start.get("character").getAsInt() + 1 : 1,
                    container));
            }
            if (obj.has("children") && obj.get("children").isJsonArray()) {
                for (JsonElement child : obj.getAsJsonArray("children")) {
                    if (out.size() >= 300) break;
                    addSymbol(out, child, container.isEmpty() ? name : container);
                }
            }
        }
        return out;
    }

    private void addSymbol(List<Symbol> out, JsonElement element, String container) {
        if (element == null || !element.isJsonObject()) return;
        JsonObject obj = element.getAsJsonObject();
        String name = obj.has("name") ? obj.get("name").getAsString() : "";
        int kind = obj.has("kind") ? obj.get("kind").getAsInt() : 0;
        JsonObject range = obj.has("selectionRange") && obj.get("selectionRange").isJsonObject()
            ? obj.getAsJsonObject("selectionRange")
            : obj.has("range") ? obj.getAsJsonObject("range") : null;
        if (range != null && range.has("start")) {
            JsonObject start = range.getAsJsonObject("start");
            out.add(new Symbol(name, kind,
                start.has("line") ? start.get("line").getAsInt() + 1 : 1,
                start.has("character") ? start.get("character").getAsInt() + 1 : 1,
                container));
        }
        if (obj.has("children") && obj.get("children").isJsonArray()) {
            for (JsonElement child : obj.getAsJsonArray("children")) {
                addSymbol(out, child, name);
            }
        }
    }

    private List<TextEdit> parseWorkspaceEdit(JsonElement result) {
        List<TextEdit> edits = new ArrayList<>();
        if (result == null || !result.isJsonObject()) return edits;
        JsonObject obj = result.getAsJsonObject();
        if (obj.has("changes") && obj.get("changes").isJsonObject()) {
            JsonObject changes = obj.getAsJsonObject("changes");
            for (Map.Entry<String, JsonElement> entry : changes.entrySet()) {
                addEdits(edits, pathOf(entry.getKey()), entry.getValue());
            }
        }
        if (obj.has("documentChanges") && obj.get("documentChanges").isJsonArray()) {
            for (JsonElement element : obj.getAsJsonArray("documentChanges")) {
                if (!element.isJsonObject()) continue;
                JsonObject change = element.getAsJsonObject();
                if (!change.has("textDocument") || !change.has("edits")) continue;
                String uri = change.getAsJsonObject("textDocument").get("uri").getAsString();
                addEdits(edits, pathOf(uri), change.get("edits"));
            }
        }
        return edits;
    }

    private void addEdits(List<TextEdit> out, String file, JsonElement array) {
        if (array == null || !array.isJsonArray()) return;
        for (JsonElement element : array.getAsJsonArray()) {
            if (!element.isJsonObject()) continue;
            JsonObject edit = element.getAsJsonObject();
            JsonObject range = edit.has("range") ? edit.getAsJsonObject("range") : null;
            if (range == null) continue;
            JsonObject start = range.getAsJsonObject("start");
            JsonObject end = range.getAsJsonObject("end");
            String text = edit.has("newText") ? edit.get("newText").getAsString() : "";
            out.add(new TextEdit(file,
                start.get("line").getAsInt() + 1, start.get("character").getAsInt() + 1,
                end.get("line").getAsInt() + 1, end.get("character").getAsInt() + 1,
                text));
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

    private void drainStderr(Process proc, Server server) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[2048];
            try (InputStream in = proc.getErrorStream()) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    String text = new String(buf, 0, n, StandardCharsets.UTF_8).trim();
                    Log.d(TAG, "stderr: " + text);
                    synchronized (server.stderrTail) {
                        server.stderrTail.append(text).append('\n');
                        // Keep only the last few KB: enough for a crash reason.
                        if (server.stderrTail.length() > 4096) {
                            server.stderrTail.delete(0,
                                server.stderrTail.length() - 4096);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }, "lsp-stderr");
        t.setDaemon(true);
        t.start();
    }

    /** True when the first command word resolves to an executable inside Linux. */
    private boolean commandAvailable(String executable, String workdir) {
        if (executable == null || executable.trim().isEmpty()) return false;
        try {
            int status = backend.executeCapture(
                new ExecRequest(
                    java.util.Arrays.asList("bash", "-c",
                        "command -v \"$1\" >/dev/null 2>&1", "larv-check", executable),
                    workdir, false),
                new EmbeddedLinuxBackend.OutputSink() {
                    @Override public void onStdout(byte[] data, int len) { }
                    @Override public void onStderr(byte[] data, int len) { }
                    @Override public void onExit(int code) { }
                });
            return status == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private void notifyStartFailure(String lang, String message) {
        if (callback == null) return;
        notifyStatus(servers.get(lang), STATE_FAILED, String.valueOf(message));
        String text = "Language server '" + lang + "' could not start. "
            + "Install '" + (indexOf(lang) >= 0 ? PACKAGES[indexOf(lang)] : lang) + "' first."
            + (message == null ? "" : " (" + message + ")");
        Diagnostic d = new Diagnostic(lang + ".lsp", 1, 1, text, Diagnostic.Severity.WARNING);
        callback.onDiagnostics(lang + ".lsp", Collections.singletonList(d));
    }

    /** True once the initialize handshake finished for this language. */
    public boolean isReady(String lang) {
        Server server = servers.get(lang);
        return server != null && server.ready;
    }

    public void stop(String lang) {
        Server server;
        synchronized (servers) {
            server = servers.remove(lang);
        }
        if (server != null) server.shutdown();
    }

    public void stopAll() {
        java.util.List<String> langs;
        synchronized (servers) {
            langs = new ArrayList<>(servers.keySet());
        }
        for (String lang : langs) stop(lang);
    }

    private static String fileUri(File file) {
        return file.toURI().toString();
    }

    private static String pathOf(String uri) {
        try {
            return uri.startsWith("file://") ? new java.net.URI(uri).getPath() : uri;
        } catch (Exception e) {
            return uri;
        }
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
        /** True between start() and the process being attached (or failing). */
        volatile boolean starting;
        volatile boolean stopRequested;
        /** First process failure before ready, for an honest LSP panel. */
        volatile String startupError;
        /** Last stderr lines, so a silent exit can explain itself. */
        final StringBuilder stderrTail = new StringBuilder();
        int initializeId = -1;
        /** Document the server currently has open (null before the first didOpen). */
        volatile String activeUri;
        /** Latest file/content requested while the server was still starting. */
        volatile String pendingFile;
        volatile String pendingContent;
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
                String json = gson.toJson(message);
                Log.d(TAG, lang + " >> " + json);
                writeFrame(stdin, json);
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
            boolean wasReady = ready;
            try {
                String line;
                while (running && (line = stdout.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    if (!line.toLowerCase().startsWith("content-length:")) {
                        // Eclipse prints startup errors on stdout; keep them
                        // instead of discarding the reason the server died.
                        Log.d(TAG, lang + " stdout: " + line);
                        synchronized (stderrTail) {
                            stderrTail.append("[out] ").append(line).append('\n');
                        }
                        continue;
                    }
                    int length = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
                    // Skip remaining headers.
                    while ((line = stdout.readLine()) != null && !line.isEmpty()) { }
                    byte[] body = new byte[length];
                    stdout.readFully(body);
                    String json = new String(body, StandardCharsets.UTF_8);
                    Log.d(TAG, lang + " << " + json);
                    handle(json);
                }
            } catch (Exception e) {
                if (running) Log.w(TAG, "LSP read ended for " + lang, e);
                if (!wasReady && startupError == null) {
                    startupError = e.getMessage();
                }
            } finally {
                boolean wasRunning = running;
                boolean exitedReady = ready;
                running = false;
                ready = false;
                int exit = -1;
                try {
                    if (process != null) exit = process.waitFor();
                } catch (Exception ignored) {
                }
                if (!wasReady && !exitedReady && !stopRequested && wasRunning) {
                    StringBuilder message = new StringBuilder("server exited before initialize");
                    if (exit != -1) message.append(" (exit ").append(exit).append(')');
                    if (startupError != null) message.append(": ").append(startupError);
                    String tail;
                    synchronized (stderrTail) {
                        tail = stderrTail.toString().trim();
                    }
                    if (!tail.isEmpty()) message.append("\n").append(tail);
                    notifyStatus(this, STATE_FAILED, message.toString());
                } else {
                    notifyStatus(this, STATE_STOPPED, "Language server stopped");
                }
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
                        // Open whatever file was requested while starting, with
                        // its newest content, so diagnostics begin immediately.
                        executor.execute(() -> {
                            String file = pendingFile;
                            if (running && ready && file != null
                                && !fileUri(new File(file)).equals(activeUri)) {
                                openNow(this, lang, file, pendingContent);
                            }
                        });
                    } else {
                        String error = obj.has("error") ? obj.get("error").toString() : null;
                        deliverResponse(id,
                            obj.has("result") ? obj.get("result") : null, error);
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
                Log.d(TAG, lang + ": " + result.size() + " diagnostics for " + pathOf(uri));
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

        void shutdown() {
            stopRequested = true;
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
