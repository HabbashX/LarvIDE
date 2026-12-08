package com.larv.ide.ui.activity;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.larv.ide.R;
import com.larv.ide.infrastructure.agent.AgentConfig;
import com.larv.ide.infrastructure.agent.AgentEngine;
import com.larv.ide.infrastructure.agent.AgentFileChanges;
import com.larv.ide.infrastructure.agent.AgentMessage;
import com.larv.ide.infrastructure.agent.AgentSession;
import com.larv.ide.infrastructure.agent.AgentStore;
import com.larv.ide.infrastructure.agent.AgentTools;
import com.larv.ide.infrastructure.agent.EmbeddedCommandRunner;
import com.larv.ide.infrastructure.agent.TokenEstimator;
import com.larv.ide.infrastructure.model.Project;
import com.larv.ide.infrastructure.project.ProjectManager;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.ui.adapter.AgentChatAdapter;
import com.larv.ide.ui.dialog.AgentSettingsDialog;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Larv Agent: a session-based coding agent that reads, edits and runs the
 * project through tool calls. Each session keeps its own memory on disk and
 * tracks its context window and token usage.
 */
public class AgentActivity extends AppCompatActivity implements AgentChatAdapter.Listener {

    public static final String EXTRA_PROJECT_PATH = "projectPath";
    public static final String EXTRA_ACTIVE_FILE = "activeFile";

    private static final String KEY_PROJECT = "agentLastProject";

    /** Slash commands: label, one-line description, expanded prompt. */
    private static final String[][] COMMANDS = {
        {"/explain", "Explain this project and how it is structured",
            "Explain this project and how it is structured. Read the key files first."},
        {"/fix", "Find and fix the bug in the current file",
            "Find and fix the bug in the current file."},
        {"/run", "Build and run the application, then fix errors",
            "Build and run the application. Read the build files first, run it with the "
                + "project's own tooling, and fix any errors you find."},
        {"/test", "Run the project's tests and fix failures",
            "Run the project's tests and fix any failures."},
        {"/review", "Review my latest changes and list problems",
            "Review my latest changes and list the problems you find. Do not change "
                + "anything yet."},
        {"/plan", "Plan first: no files change until you approve",
            "Plan this task step by step. Inspect the project, then propose a short plan "
                + "with the files you would change and why. Do not modify files or run "
                + "commands until I approve."},
    };

    private static final int MAX_PROJECT_FILES = 500;
    private static final int MAX_MENTIONS = 3;
    private static final int MAX_MENTION_CHARS = 60_000;

    private AgentConfig config;
    private AgentStore store;
    private AgentSession session;
    private AgentEngine engine;
    private EmbeddedLinuxBackend embeddedBackend;

    private ExecutorService engineExecutor;
    private ExecutorService ioExecutor;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final Handler main = new Handler(Looper.getMainLooper());

    private RecyclerView chat;
    private AgentChatAdapter adapter;
    private View emptyView;
    private com.larv.ide.ui.view.LarvMascotView mascot;
    private EditText input;
    private TextView sendButton;
    private TextView stopButton;
    private TextView titleView;
    private TextView projectView;
    private TextView contextText;
    private ProgressBar contextBar;
    private TextView summaryChip;
    private com.larv.ide.ui.view.AgentAvatarView agentAvatar;

    private String pendingProjectPath = "";
    private String activeFilePath = "";
    private boolean running;
    /** Plan mode for the current run: mutating tools are refused. */
    private boolean planOnly;
    /** "Allow for this session" answered in an approval dialog. */
    private boolean allowAllCommands;
    private boolean allowAllEdits;
    private String status = "Thinking";
    private String error;

    private LinearLayout suggestionsBar;
    private List<String> projectFiles = new ArrayList<>();
    private final List<String> suggestionValues = new ArrayList<>();

    private final StringBuilder liveText = new StringBuilder();
    private final List<AgentMessage.ToolCall> liveCalls = new ArrayList<>();
    private boolean liveFlushScheduled;

    private int lastContextUsed;
    private int lastContextWindow;
    private long totalPrompt;
    private long totalCompletion;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_agent);
        com.larv.ide.ui.ImmersiveMode.apply(this);

        config = AgentConfig.load(this);
        store = AgentStore.forApp(this);
        embeddedBackend = new EmbeddedLinuxBackend(this);
        engineExecutor = Executors.newSingleThreadExecutor();
        ioExecutor = Executors.newSingleThreadExecutor();

        String requestedProject = getIntent().getStringExtra(EXTRA_PROJECT_PATH);
        if (requestedProject == null) requestedProject = "";
        String activeFile = getIntent().getStringExtra(EXTRA_ACTIVE_FILE);
        activeFilePath = activeFile == null ? "" : activeFile;
        String projectPath = requestedProject;
        if (projectPath.isEmpty()) {
            projectPath = getSharedPreferences(AgentConfig.PREFS, Context.MODE_PRIVATE)
                .getString(KEY_PROJECT, "");
        }
        pendingProjectPath = projectPath;
        lastContextWindow = config.contextWindow;

        bindViews();
        loadProjectFiles();

        String lastId = prefs().getString(AgentConfig.KEY_LAST_SESSION, null);
        AgentSession last = store.load(lastId);
        // Reopen the previous session only when it belongs to the project the
        // agent was just opened from; otherwise the agent would edit a project
        // the user is not looking at.
        boolean sameProject = last != null
            && (requestedProject.isEmpty()
                || last.projectPath == null || last.projectPath.isEmpty()
                || samePath(requestedProject, last.projectPath));
        if (sameProject) {
            adopt(last);
        } else {
            showEmpty();
        }
        updateContextText();
    }

    private static boolean samePath(String a, String b) {
        if (a == null || b == null) return false;
        try {
            return new File(a).getCanonicalPath().equals(new File(b).getCanonicalPath());
        } catch (Exception e) {
            return a.equals(b);
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(AgentConfig.PREFS, Context.MODE_PRIVATE);
    }

    private void bindViews() {
        chat = findViewById(R.id.agentChat);
        emptyView = findViewById(R.id.agentEmpty);
        mascot = findViewById(R.id.agentMascot);
        input = findViewById(R.id.agentInput);
        sendButton = findViewById(R.id.btnAgentSend);
        stopButton = findViewById(R.id.btnAgentStop);
        titleView = findViewById(R.id.agentTitle);
        projectView = findViewById(R.id.agentProject);
        contextText = findViewById(R.id.agentContextText);
        contextBar = findViewById(R.id.agentContextBar);
        summaryChip = findViewById(R.id.agentSummaryChip);
        summaryChip.setOnClickListener(v -> {
            if (session == null || session.summary == null) return;
            new AlertDialog.Builder(this)
                .setTitle("Compressed memory")
                .setMessage(session.summary)
                .setPositiveButton("OK", null)
                .show();
        });
        agentAvatar = findViewById(R.id.agentAvatar);

        adapter = new AgentChatAdapter(this, this);
        chat.setLayoutManager(new LinearLayoutManager(this));
        chat.setItemAnimator(null);
        chat.setAdapter(adapter);

        findViewById(R.id.btnAgentBack).setOnClickListener(v -> {
            if (running) {
                stopAgent();
            } else {
                finish();
            }
        });
        findViewById(R.id.btnAgentNew).setOnClickListener(v -> {
            if (guardRunning()) return;
            newSession();
        });
        findViewById(R.id.btnAgentSessions).setOnClickListener(v -> {
            if (guardRunning()) return;
            showSessions();
        });
        findViewById(R.id.btnAgentSettings).setOnClickListener(v -> {
            if (guardRunning()) return;
            AgentSettingsDialog.show(this, config, () -> {
                lastContextWindow = config.contextWindow;
                updateContextText();
                refreshHeader();
            });
        });
        projectView.setOnClickListener(v -> {
            if (guardRunning()) return;
            showProjectPicker();
        });
        sendButton.setOnClickListener(v -> sendMessage());
        stopButton.setOnClickListener(v -> stopAgent());

        suggestionsBar = findViewById(R.id.agentComposerSuggestions);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override public void afterTextChanged(Editable s) {
                updateSuggestions();
            }
        });

        TextView suggest1 = findViewById(R.id.agentSuggest1);
        TextView suggest2 = findViewById(R.id.agentSuggest2);
        TextView suggest3 = findViewById(R.id.agentSuggest3);
        suggest1.setText("Explain this project and how it's structured");
        suggest2.setText("Find and fix a bug in the current file");
        suggest3.setText("Add a feature, then build and run the app");
        suggest1.setOnClickListener(v -> {
            input.setText(suggest1.getText());
            sendMessage();
        });
        suggest2.setOnClickListener(v -> {
            input.setText(suggest2.getText());
            sendMessage();
        });
        suggest3.setOnClickListener(v -> {
            input.setText(suggest3.getText());
            sendMessage();
        });
    }

    private void setMascotState(String state) {
        if (mascot != null) mascot.setLarvState(state);
    }

    /* --------------------------------------------------------------------- */
    /* Sessions                                                              */
    /* --------------------------------------------------------------------- */

    private void adopt(AgentSession loaded) {
        if (loaded == null) {
            showEmpty();
            return;
        }
        session = loaded;
        if (session.projectPath != null && !session.projectPath.isEmpty()) {
            pendingProjectPath = session.projectPath;
        }
        running = false;
        error = null;
        liveText.setLength(0);
        liveCalls.clear();
        totalPrompt = session.promptTokens;
        totalCompletion = session.completionTokens;
        lastContextUsed = session.lastContextTokens;
        lastContextWindow = config.contextWindow;
        prefs().edit().putString(AgentConfig.KEY_LAST_SESSION, session.id).apply();
        loadProjectFiles();
        renderSession();
    }

    private void newSession() {
        session = null;
        running = false;
        error = null;
        status = "Thinking";
        liveText.setLength(0);
        liveCalls.clear();
        totalPrompt = 0;
        totalCompletion = 0;
        lastContextUsed = 0;
        lastContextWindow = config.contextWindow;
        prefs().edit().remove(AgentConfig.KEY_LAST_SESSION).apply();
        adapter.submit(new ArrayList<>(), false, status, null);
        showEmpty();
        refreshHeader();
        updateSummaryChip();
        updateContextText();
        loadProjectFiles();
    }

    private void updateSummaryChip() {
        boolean show = session != null && session.summary != null
            && !session.summary.isEmpty();
        summaryChip.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void renderSession() {
        boolean showEmpty = session == null || session.isEmpty();
        adapter.submit(snapshotMessages(), running, status, error);
        emptyView.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
        chat.setVisibility(showEmpty ? View.GONE : View.VISIBLE);
        refreshHeader();
        updateSummaryChip();
        updateContextText();
        scrollToBottom();
    }

    /**
     * The engine appends to the session on its own thread; the UI only ever
     * renders a snapshot taken under the same lock.
     */
    private List<AgentMessage> snapshotMessages() {
        if (session == null) return new ArrayList<>();
        synchronized (session.messages) {
            return new ArrayList<>(session.messages);
        }
    }

    private void showEmpty() {
        emptyView.setVisibility(View.VISIBLE);
        chat.setVisibility(View.GONE);
        refreshHeader();
    }

    private void refreshHeader() {
        String title = session != null && session.title != null ? session.title : "Larv Agent";
        titleView.setText(title);
        String path = session != null && session.projectPath != null
            && !session.projectPath.isEmpty() ? session.projectPath : pendingProjectPath;
        if (path == null || path.isEmpty()) {
            projectView.setText("No project · tap to choose");
        } else {
            projectView.setText(new File(path).getName() + " · tap to change");
        }
    }

    private void showSessions() {
        ioExecutor.execute(() -> {
            List<AgentSession> sessions = store.list();
            post(() -> buildSessionsDialog(sessions));
        });
    }

    private void buildSessionsDialog(List<AgentSession> sessions) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        list.setPadding(pad, dp(8), pad, dp(8));

        if (sessions.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("No sessions yet. Send the first message to start one.");
            none.setTextColor(getColorCompat(R.color.text_secondary));
            none.setTextSize(12);
            list.addView(none);
        }

        AlertDialog[] ref = new AlertDialog[1];
        for (AgentSession s : sessions) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView name = new TextView(this);
            name.setText(s.title == null ? "Session" : s.title);
            name.setTextSize(13);
            name.setTextColor(getColorCompat(R.color.text_primary));
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(name);

            TextView sub = new TextView(this);
            String project = s.projectPath == null || s.projectPath.isEmpty()
                ? "no project" : new File(s.projectPath).getName();
            sub.setText(project + " · " + s.messageCount() + " msgs · ↑"
                + TokenEstimator.format(s.promptTokens) + " ↓"
                + TokenEstimator.format(s.completionTokens) + " · " + ago(s.updatedAt));
            sub.setTextSize(10);
            sub.setTextColor(getColorCompat(R.color.text_disabled));
            texts.addView(sub);
            row.addView(texts);

            TextView rename = new TextView(this);
            rename.setText("Rename");
            rename.setTextSize(10);
            rename.setTextColor(getColorCompat(R.color.text_secondary));
            rename.setPadding(dp(6), dp(6), dp(6), dp(6));
            rename.setOnClickListener(v -> showRenameDialog(s, ref));
            row.addView(rename);

            TextView share = new TextView(this);
            share.setText("Share");
            share.setTextSize(10);
            share.setTextColor(getColorCompat(R.color.text_secondary));
            share.setPadding(dp(6), dp(6), dp(6), dp(6));
            share.setOnClickListener(v -> shareSession(s));
            row.addView(share);

            TextView delete = new TextView(this);
            delete.setText("\u2715");
            delete.setTextSize(14);
            delete.setTextColor(getColorCompat(R.color.text_disabled));
            delete.setPadding(dp(8), dp(6), dp(6), dp(6));
            delete.setOnClickListener(v -> confirmDelete(s, ref));
            row.addView(delete);

            row.setOnClickListener(v -> {
                if (ref[0] != null) ref[0].dismiss();
                loadSession(s.id);
            });
            list.addView(row);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        ref[0] = new AlertDialog.Builder(this)
            .setTitle("Sessions")
            .setView(scroll)
            .setPositiveButton("New session", (d, w) -> newSession())
            .setNegativeButton("Close", null)
            .show();
    }

    private void showRenameDialog(AgentSession target, AlertDialog[] parentRef) {
        EditText field = new EditText(this);
        field.setText(target.title == null ? "" : target.title);
        field.setSingleLine(true);
        field.setTextColor(getColorCompat(R.color.text_primary));
        field.setHint("Session name");
        field.setHintTextColor(getColorCompat(R.color.text_disabled));
        field.setBackgroundResource(R.drawable.edittext_ide);
        int pad = dp(10);
        field.setPadding(pad, pad, pad, pad);
        new AlertDialog.Builder(this)
            .setTitle("Rename session")
            .setView(field)
            .setPositiveButton("Rename", (d, w) -> {
                String title = field.getText().toString().trim();
                if (title.isEmpty()) return;
                if (parentRef[0] != null) parentRef[0].dismiss();
                ioExecutor.execute(() -> {
                    AgentSession loaded = store.load(target.id);
                    if (loaded != null) {
                        loaded.title = title;
                        store.save(loaded);
                    }
                    post(this::showSessions);
                });
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    /** Exports the conversation as Markdown through the system share sheet. */
    private void shareSession(AgentSession target) {
        ioExecutor.execute(() -> {
            AgentSession full = store.load(target.id);
            if (full == null) return;
            StringBuilder sb = new StringBuilder();
            sb.append("# ").append(full.title == null ? "Larv Agent session" : full.title)
                .append("\n\n");
            if (full.projectPath != null && !full.projectPath.isEmpty()) {
                sb.append("Project: ").append(full.projectPath).append("\n\n");
            }
            synchronized (full.messages) {
                for (AgentMessage m : full.messages) {
                    if (m.isUser()) {
                        sb.append("## User\n\n").append(m.displayText()).append("\n\n");
                    } else if (m.isAssistant()) {
                        if (m.content != null && !m.content.isEmpty()) {
                            sb.append("## Assistant\n\n").append(m.content).append("\n\n");
                        }
                        if (m.hasToolCalls()) {
                            for (AgentMessage.ToolCall call : m.toolCalls) {
                                sb.append("Tool call: `").append(call.name)
                                    .append("`\n\n");
                            }
                        }
                    } else if (m.isTool()) {
                        String result = m.content == null ? "" : m.content;
                        if (result.length() > 800) {
                            result = result.substring(0, 800) + "\n…";
                        }
                        sb.append("<details><summary>").append(m.toolName)
                            .append(" result</summary>\n\n```\n").append(result)
                            .append("\n```\n\n</details>\n\n");
                    }
                }
            }
            final String text = sb.toString();
            post(() -> {
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_SUBJECT,
                    full.title == null ? "Larv Agent session" : full.title);
                intent.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(intent, "Share session"));
            });
        });
    }

    private void confirmDelete(AgentSession target, AlertDialog[] parentRef) {
        new AlertDialog.Builder(this)
            .setTitle("Delete session?")
            .setMessage(target.title + "\n\nThis removes its memory permanently.")
            .setPositiveButton("Delete", (d, w) -> {
                if (parentRef[0] != null) parentRef[0].dismiss();
                ioExecutor.execute(() -> {
                    store.delete(target.id);
                    if (session != null && target.id.equals(session.id)) {
                        post(this::newSession);
                    }
                    post(this::showSessions);
                });
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void loadSession(String id) {
        ioExecutor.execute(() -> {
            AgentSession loaded = store.load(id);
            post(() -> adopt(loaded));
        });
    }

    /* --------------------------------------------------------------------- */
    /* Project                                                               */
    /* --------------------------------------------------------------------- */

    private void showProjectPicker() {
        ProjectManager manager = new ProjectManager(this);
        List<Project> projects = manager.getProjects();
        List<String> names = new ArrayList<>();
        List<String> paths = new ArrayList<>();
        for (Project p : projects) {
            names.add(p.getName());
            paths.add(p.getPath());
        }
        names.add("Enter a path…");
        paths.add(null);

        new AlertDialog.Builder(this)
            .setTitle("Project for this session")
            .setItems(names.toArray(new String[0]), (d, which) -> {
                String path = paths.get(which);
                if (path == null) {
                    promptProjectPath();
                } else {
                    setProjectPath(path);
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void promptProjectPath() {
        EditText field = new EditText(this);
        field.setText(pendingProjectPath);
        field.setHint("/path/to/project");
        field.setTextSize(13);
        field.setTextColor(getColorCompat(R.color.text_primary));
        field.setHintTextColor(getColorCompat(R.color.text_disabled));
        field.setPadding(dp(12), dp(8), dp(12), dp(8));
        int pad = dp(16);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(pad, dp(8), pad, 0);
        wrap.addView(field, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
            .setTitle("Project path")
            .setView(wrap)
            .setPositiveButton("Use", (d, w) -> setProjectPath(field.getText().toString().trim()))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void setProjectPath(String path) {
        pendingProjectPath = path == null ? "" : path;
        if (session != null) {
            session.projectPath = pendingProjectPath;
            store.save(session);
        }
        prefs().edit().putString(KEY_PROJECT, pendingProjectPath).apply();
        refreshHeader();
        loadProjectFiles();
    }

    /* --------------------------------------------------------------------- */
    /* Sending                                                               */
    /* --------------------------------------------------------------------- */

    private void sendMessage() {
        if (running) return;
        String raw = input.getText().toString().trim();
        if (raw.isEmpty()) return;
        if (!config.isReady()) {
            toast("Add your provider, model and API key first");
            AgentSettingsDialog.show(this, config, () -> refreshHeader());
            return;
        }
        if (session == null) {
            session = new AgentSession(store.newSessionId(), pendingProjectPath);
        }
        if (session.projectPath == null || session.projectPath.isEmpty()) {
            toast("Choose the project the agent should work in");
            showProjectPicker();
            return;
        }
        // /plan runs the turn in read-only mode: the agent may inspect the
        // project and propose a plan, but cannot write files or run commands.
        planOnly = raw.equals("/plan") || raw.startsWith("/plan ");
        String text = attachMentions(expandCommand(raw));
        if (planOnly) {
            text += "\n\n(Plan mode is on: no file changes and no commands are possible "
                + "right now. Propose the plan and wait for approval.)";
        }
        // Tell the agent what the user is looking at, so it does not have to
        // ask or guess which file the request is about.
        if (!activeFilePath.isEmpty() && !text.contains(activeFilePath)) {
            text += "\n\n[Context: the user is currently editing " + activeFilePath + "]";
        }
        AgentMessage userMessage = AgentMessage.user(text);
        userMessage.display = raw;
        session.messages.add(userMessage);
        session.maybeTitleFromFirstMessage();
        store.save(session);
        prefs().edit().putString(AgentConfig.KEY_LAST_SESSION, session.id).apply();
        refreshHeader();

        input.setText("");
        suggestionsBar.setVisibility(View.GONE);
        error = null;
        status = "Thinking";
        liveText.setLength(0);
        liveCalls.clear();
        running = true;
        updateControls();
        setAgentState(com.larv.ide.ui.view.AgentAvatarView.STATE_THINKING);
        setMascotState("thinking");
        adapter.submit(snapshotMessages(), true, status, null);
        emptyView.setVisibility(View.GONE);
        chat.setVisibility(View.VISIBLE);
        scrollToBottom();
        startRun();
    }

    private void startRun() {
        cancelled.set(false);
        final AgentSession active = session;
        final AgentEngine runEngine = new AgentEngine(
            new EmbeddedCommandRunner(embeddedBackend, active.projectPath, cancelled::get));
        runEngine.setApproval(this::requestApproval);
        runEngine.setReadOnly(planOnly);
        engine = runEngine;
        engineExecutor.execute(() ->
            runEngine.run(active, config, store, engineListener, cancelled));
    }

    /**
     * Blocking approval invoked from the agent's worker thread. Commands are
     * confirmed by default; edit review is opt-in. "Allow for this session"
     * stops further prompts until the activity closes.
     */
    private boolean requestApproval(String kind, String title, String detail) {
        boolean isCommand = AgentTools.Approval.KIND_COMMAND.equals(kind);
        if (isCommand) {
            if (allowAllCommands
                || !prefs().getBoolean("agentConfirmCommands", true)) return true;
        } else {
            if (allowAllEdits || !prefs().getBoolean("agentReviewEdits", false)) return true;
        }
        final java.util.concurrent.CountDownLatch latch =
            new java.util.concurrent.CountDownLatch(1);
        final boolean[] allowed = {false};
        post(() -> {
            if (isFinishing() || isDestroyed()) {
                latch.countDown();
                return;
            }
            new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(detail)
                .setPositiveButton("Allow", (d, w) -> {
                    allowed[0] = true;
                    latch.countDown();
                })
                .setNeutralButton("Allow for this session", (d, w) -> {
                    if (isCommand) allowAllCommands = true;
                    else allowAllEdits = true;
                    allowed[0] = true;
                    latch.countDown();
                })
                .setNegativeButton("Deny", (d, w) -> latch.countDown())
                .setOnCancelListener(d -> latch.countDown())
                .show();
        });
        try {
            if (!latch.await(5, java.util.concurrent.TimeUnit.MINUTES)) return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return allowed[0];
    }

    private void stopAgent() {
        cancelled.set(true);
        if (engine != null) engine.cancel();
        status = "Stopping…";
        adapter.setStatus(status);
        setMascotState("thinking");
    }

    private void setAgentState(int state) {
        if (agentAvatar != null) agentAvatar.setAgentState(state);
    }

    private final AgentEngine.Listener engineListener = new AgentEngine.Listener() {
        @Override public void onTextDelta(String delta) {
            post(() -> {
                if (liveText.length() == 0) {
                    setAgentState(com.larv.ide.ui.view.AgentAvatarView.STATE_WRITING);
                    setMascotState("writing");
                }
                liveText.append(delta);
                scheduleLiveFlush();
            });
        }

        @Override public void onAssistantCommitted(AgentMessage message) {
            post(() -> {
                liveText.setLength(0);
                liveCalls.clear();
                error = null;
                adapter.submit(snapshotMessages(), running, status, null);
                scrollToBottom();
            });
        }

        @Override public void onToolStarted(AgentMessage.ToolCall call) {
            post(() -> {
                setAgentState(com.larv.ide.ui.view.AgentAvatarView.STATE_THINKING);
                setMascotState("thinking");
                liveCalls.add(call);
                scheduleLiveFlush();
            });
        }

        @Override public void onToolArgs(String callId, String args) {
            post(() -> scheduleLiveFlush());
        }

        @Override public void onToolOutput(String callId, String chunk) {
            post(() -> adapter.onLiveOutput(callId, chunk));
        }

        @Override public void onToolFinished(AgentMessage.ToolCall call, String result,
                                             boolean isError) {
            post(() -> {
                adapter.submit(snapshotMessages(), running, status, error);
                scrollToBottom();
            });
        }

        @Override public void onUsage(long promptTotal, long completionTotal) {
            post(() -> {
                totalPrompt = promptTotal;
                totalCompletion = completionTotal;
                updateContextText();
            });
        }

        @Override public void onContext(int usedTokens, int windowTokens) {
            post(() -> {
                lastContextUsed = usedTokens;
                lastContextWindow = windowTokens;
                updateContextText();
            });
        }

        @Override public void onStatus(String newStatus) {
            post(() -> {
                status = newStatus;
                adapter.setStatus(newStatus);
            });
        }

        @Override public void onSummaryUpdated(String summary) {
            post(() -> updateSummaryChip());
        }

        @Override public void onError(String message) {
            post(() -> {
                error = message;
                setAgentState(com.larv.ide.ui.view.AgentAvatarView.STATE_ERROR);
                setMascotState("error");
                adapter.submit(snapshotMessages(), false, status, error);
            });
        }

        @Override public void onFinished() {
            post(() -> {
                running = false;
                planOnly = false;
                liveText.setLength(0);
                liveCalls.clear();
                adapter.submit(snapshotMessages(), false, status, error);
                updateControls();
                scrollToBottom();
                setAgentState(error == null
                    ? com.larv.ide.ui.view.AgentAvatarView.STATE_DONE
                    : com.larv.ide.ui.view.AgentAvatarView.STATE_ERROR);
                setMascotState(error == null ? "done" : "error");
                main.postDelayed(() -> {
                    if (running || isFinishing() || isDestroyed()) return;
                    setAgentState(com.larv.ide.ui.view.AgentAvatarView.STATE_IDLE);
                    setMascotState("");
                }, 1400);
            });
        }
    };

    private void scheduleLiveFlush() {
        if (liveFlushScheduled) return;
        liveFlushScheduled = true;
        long delay = liveText.length() > 30_000 ? 250 : 80;
        main.postDelayed(() -> {
            liveFlushScheduled = false;
            adapter.setLiveText(liveText.toString());
            adapter.setLiveCalls(liveCalls);
            scrollToBottomIfNearBottom();
        }, delay);
    }

    private void updateControls() {
        sendButton.setVisibility(running ? View.GONE : View.VISIBLE);
        stopButton.setVisibility(running ? View.VISIBLE : View.GONE);
        sendButton.setAlpha(running ? 0.4f : 1f);
        input.setEnabled(!running);
    }

    private boolean guardRunning() {
        if (!running) return false;
        toast("Stop the agent first, or wait for it to finish");
        return true;
    }

    /* --------------------------------------------------------------------- */
    /* Context meter                                                         */
    /* --------------------------------------------------------------------- */

    /**
     * State shown by the context meter. The bar animates between snapshots so
     * usage changes read as motion instead of numbers jumping.
     */
    private static final class MeterState {
        int context;
        int window;
        long prompt;
        long completion;

        MeterState copy() {
            MeterState m = new MeterState();
            m.context = context;
            m.window = window;
            m.prompt = prompt;
            m.completion = completion;
            return m;
        }
    }

    private MeterState shownMeter = new MeterState();
    private android.animation.ValueAnimator meterAnimator;

    private void updateContextText() {
        MeterState to = new MeterState();
        to.context = lastContextUsed;
        to.window = lastContextWindow > 0 ? lastContextWindow : config.contextWindow;
        to.prompt = totalPrompt;
        to.completion = totalCompletion;

        if (meterAnimator != null) meterAnimator.cancel();
        if (com.larv.ide.ui.view.Motion.reduced(this)) {
            shownMeter = to;
            renderMeter(shownMeter);
            return;
        }
        final MeterState from = shownMeter.copy();
        meterAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f);
        meterAnimator.setDuration(380);
        meterAnimator.setInterpolator(
            new android.view.animation.DecelerateInterpolator());
        meterAnimator.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            MeterState cur = new MeterState();
            cur.context = Math.round(from.context + (to.context - from.context) * f);
            cur.window = Math.round(from.window + (to.window - from.window) * f);
            cur.prompt = Math.round(from.prompt + (to.prompt - from.prompt) * f);
            cur.completion = Math.round(from.completion + (to.completion - from.completion) * f);
            renderMeter(cur);
        });
        meterAnimator.start();
        shownMeter = to;
    }

    private void renderMeter(MeterState m) {
        int window = m.window > 0 ? m.window : 1;
        int percent = (int) Math.min(100, Math.round(100.0 * m.context / window));
        contextBar.setProgress(percent);
        int colorRes = percent >= 85 ? R.color.error
            : percent >= 60 ? R.color.warning : R.color.agent_accent;
        contextBar.setProgressTintList(android.content.res.ColorStateList.valueOf(
            androidx.core.content.ContextCompat.getColor(this, colorRes)));
        contextText.setText(TokenEstimator.format(m.context) + " / "
            + TokenEstimator.format(m.window) + " ctx · \u2191"
            + TokenEstimator.format(m.prompt) + " \u2193"
            + TokenEstimator.format(m.completion));
    }

    /* --------------------------------------------------------------------- */
    /* Adapter callbacks                                                     */
    /* --------------------------------------------------------------------- */

    @Override
    public void onUndoRequested(AgentMessage.ToolCall call, String resultJson) {
        if (session == null) return;
        JsonObject o = parseObject(resultJson);
        String path = o.has("path") ? o.get("path").getAsString() : "";
        boolean created = o.has("created") && o.get("created").getAsBoolean();
        String undoId = o.has("undoId") ? o.get("undoId").getAsString() : null;
        File undoFile = undoId == null ? null : new File(store.undoDir(session.id), undoId);
        String root = session.projectPath;
        ioExecutor.execute(() -> {
            try {
                String result = AgentTools.undo(new File(root), undoFile, path, created);
                AgentFileChanges.report(new File(root, path).getAbsolutePath());
                post(() -> {
                    adapter.markUndone(call.id);
                    toast(result);
                });
            } catch (Exception e) {
                post(() -> toast("Undo failed: " + e.getMessage()));
            }
        });
    }

    @Override
    public void onCopyRequested(CharSequence text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("agent", text));
        toast("Copied");
    }

    /* --------------------------------------------------------------------- */
    /* Composer: slash commands and @file mentions                           */
    /* --------------------------------------------------------------------- */

    private void updateSuggestions() {
        if (suggestionsBar == null) return;
        suggestionsBar.removeAllViews();
        suggestionValues.clear();
        if (running) {
            suggestionsBar.setVisibility(View.GONE);
            return;
        }

        String text = input.getText().toString();
        int cursor = Math.max(0, Math.min(input.getSelectionStart(), text.length()));
        String before = text.substring(0, cursor);

        if (before.startsWith("/") && before.indexOf(' ') < 0) {
            String q = before.toLowerCase(Locale.ROOT);
            for (String[] command : COMMANDS) {
                if (command[0].startsWith(q)) {
                    addSuggestion("\u25B8 " + command[0] + "  \u00B7  " + command[1],
                        command[0]);
                }
            }
        } else {
            int at = before.lastIndexOf('@');
            boolean boundary = at == 0
                || (at > 0 && Character.isWhitespace(before.charAt(at - 1)));
            if (at >= 0 && boundary && before.indexOf(' ', at) < 0) {
                String q = before.substring(at + 1).toLowerCase(Locale.ROOT);
                int shown = 0;
                for (String file : projectFiles) {
                    if (shown >= 6) break;
                    if (file.toLowerCase(Locale.ROOT).contains(q)) {
                        addSuggestion("\u25B8 " + file, file);
                        shown++;
                    }
                }
            }
        }
        suggestionsBar.setVisibility(
            suggestionValues.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void addSuggestion(String label, String value) {
        suggestionValues.add(value);
        TextView row = new TextView(this);
        row.setText(label);
        row.setTextSize(11);
        row.setTextColor(getColorCompat(R.color.text_secondary));
        row.setPadding(dp(10), dp(7), dp(10), dp(7));
        row.setBackgroundResource(R.drawable.bg_agent_card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(2);
        row.setLayoutParams(lp);
        row.setOnClickListener(v -> insertSuggestion(value));
        suggestionsBar.addView(row);
    }

    private void insertSuggestion(String value) {
        String text = input.getText().toString();
        int cursor = Math.max(0, Math.min(input.getSelectionStart(), text.length()));
        String before = text.substring(0, cursor);
        String after = text.substring(cursor);
        if (value.startsWith("/")) {
            int space = before.indexOf(' ');
            String rest = space >= 0 ? before.substring(space + 1).trim() : "";
            before = value + (rest.isEmpty() ? " " : " " + rest + " ");
        } else {
            int at = before.lastIndexOf('@');
            if (at >= 0) before = before.substring(0, at);
            before = before + "@" + value + " ";
        }
        input.setText(before + after);
        input.setSelection(before.length());
        updateSuggestions();
        input.requestFocus();
    }

    /** Turns "/run" (plus optional extra text) into a full prompt. */
    private String expandCommand(String text) {
        for (String[] command : COMMANDS) {
            if (text.equals(command[0]) || text.startsWith(command[0] + " ")) {
                String rest = text.substring(command[0].length()).trim();
                String prompt = command[2];
                if ("/fix".equals(command[0]) && !activeFilePath.isEmpty()) {
                    prompt += " The user is currently editing "
                        + new File(activeFilePath).getName() + ".";
                }
                return rest.isEmpty() ? prompt : prompt + "\n\n" + rest;
            }
        }
        return text;
    }

    /** Reads @mentioned files and appends them to the message, capped. */
    private String attachMentions(String text) {
        if (session == null || session.projectPath == null
                || session.projectPath.isEmpty()) {
            return text;
        }
        Matcher m = Pattern.compile("@([^\\s]+)").matcher(text);
        StringBuilder attached = new StringBuilder();
        Set<String> seen = new HashSet<>();
        int count = 0;
        while (m.find() && count < MAX_MENTIONS) {
            String path = m.group(1).replaceAll("[,.;:)\\]}]+$", "");
            if (path.isEmpty() || !seen.add(path)) continue;
            try {
                File root = new File(session.projectPath).getCanonicalFile();
                File file = new File(root, path).getCanonicalFile();
                if (!file.getPath().startsWith(root.getPath() + File.separator)) continue;
                if (!file.isFile() || file.length() > MAX_MENTION_CHARS) continue;
                String content = readText(file, MAX_MENTION_CHARS);
                attached.append("\n\n[Attached file: ").append(path).append("]\n```")
                    .append(AgentChatAdapter.languageFor(path)).append('\n')
                    .append(content);
                if (!content.endsWith("\n")) attached.append('\n');
                attached.append("```");
                count++;
            } catch (Exception ignored) {
            }
        }
        return attached.length() == 0 ? text : text + attached;
    }

    private void loadProjectFiles() {
        String root = session != null && session.projectPath != null
            && !session.projectPath.isEmpty() ? session.projectPath : pendingProjectPath;
        if (root == null || root.isEmpty()) {
            projectFiles = new ArrayList<>();
            return;
        }
        ioExecutor.execute(() -> {
            List<String> files = new ArrayList<>();
            try {
                File base = new File(root).getCanonicalFile();
                if (base.isDirectory()) walkProject(base, base, files, 0);
            } catch (Exception ignored) {
            }
            post(() -> projectFiles = files);
        });
    }

    private static void walkProject(File root, File dir, List<String> out, int depth) {
        if (depth > 8 || out.size() >= MAX_PROJECT_FILES) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        Arrays.sort(children, Comparator.comparing(File::getName,
            String.CASE_INSENSITIVE_ORDER));
        String rootPath = root.getAbsolutePath();
        for (File c : children) {
            if (out.size() >= MAX_PROJECT_FILES) return;
            if (c.isDirectory()) {
                if (AgentTools.isIgnoredDirectory(c.getName())) continue;
                walkProject(root, c, out, depth + 1);
            } else {
                String abs = c.getAbsolutePath();
                String rel = abs.startsWith(rootPath + File.separator)
                    ? abs.substring(rootPath.length() + 1) : c.getName();
                out.add(rel.replace(File.separatorChar, '/'));
            }
        }
    }

    private static String readText(File file, int maxChars) throws Exception {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = r.read(buf)) > 0) {
                sb.append(buf, 0, n);
                if (sb.length() >= maxChars) break;
            }
            return sb.length() > maxChars ? sb.substring(0, maxChars) : sb.toString();
        }
    }

    /* --------------------------------------------------------------------- */
    /* Helpers                                                               */
    /* --------------------------------------------------------------------- */

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) com.larv.ide.ui.ImmersiveMode.apply(this);
    }

    @Override
    public void onBackPressed() {
        if (running) {
            stopAgent();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        cancelled.set(true);
        if (engine != null) engine.cancel();
        if (engineExecutor != null) engineExecutor.shutdownNow();
        if (ioExecutor != null) ioExecutor.shutdownNow();
        if (mascot != null) {
            mascot.setVisibility(View.GONE);
            mascot.destroy();
        }
        super.onDestroy();
    }

    private void post(Runnable action) {
        main.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            action.run();
        });
    }

    private void scrollToBottom() {
        if (adapter.getItemCount() > 0) {
            chat.scrollToPosition(adapter.getItemCount() - 1);
        }
    }

    private void scrollToBottomIfNearBottom() {
        LinearLayoutManager lm = (LinearLayoutManager) chat.getLayoutManager();
        if (lm == null) return;
        int last = lm.findLastVisibleItemPosition();
        if (last >= adapter.getItemCount() - 3) {
            scrollToBottom();
        }
    }

    private static JsonObject parseObject(String json) {
        try {
            return JsonParser.parseString(json == null || json.isEmpty() ? "{}" : json)
                .getAsJsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    private static String ago(long time) {
        long minutes = Math.max(0, (System.currentTimeMillis() - time) / 60_000);
        if (minutes < 1) return "now";
        if (minutes < 60) return minutes + "m ago";
        long hours = minutes / 60;
        if (hours < 24) return hours + "h ago";
        return (hours / 24) + "d ago";
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int getColorCompat(int id) {
        return androidx.core.content.ContextCompat.getColor(this, id);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
