package com.larv.ide.ui.activity;

import com.larv.ide.R;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.content.SharedPreferences;
import android.util.Log;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import com.larv.ide.infrastructure.completion.ProjectIndexer;
import com.larv.ide.infrastructure.install.PackageInstallManager;
import com.larv.ide.infrastructure.model.FileNode;

import com.larv.ide.infrastructure.model.OpenFile;
import com.larv.ide.infrastructure.model.Project;
import com.larv.ide.infrastructure.project.ProjectManager;
import com.larv.ide.infrastructure.project.ProjectRecognizer;
import com.larv.ide.infrastructure.run.RunDispatcher;
import com.larv.ide.ui.session.SessionManager;

import com.larv.ide.ui.adapter.BottomPanelAdapter;
import com.larv.ide.ui.adapter.FileTreeAdapter;
import com.larv.ide.ui.fragment.EditorFragment;


import java.io.File;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


public class MainActivity extends AppCompatActivity
        implements ProjectManager.OnProjectChangeListener,
        FileTreeAdapter.OnFileClickListener,
        EditorFragment.EditorListener {

    static final String TAG = "MainActivity";
    private static final int REQUEST_STORAGE_PERMISSION = 1001;
    private static final int REQUEST_NOTIFICATION_PERMISSION = 1002;
    private static final String PREFS_NAME = "larv_ide";
    private static final String PREF_LEFT_PANEL_WIDTH_DP = "left_panel_width_dp";
    private static final int DEFAULT_LEFT_PANEL_WIDTH_DP = 190;
    private static final String PREF_LAST_PROJECT = "last_project_path";

    SharedPreferences prefs;

    private android.widget.TextView menuFile;
    private android.widget.TextView menuEdit;
    private android.widget.TextView menuSearch;
    private android.widget.TextView menuView;
    private android.widget.TextView menuBuild;
    private android.widget.TextView menuSettings;

    private View leftToolWindowContent;
    private FrameLayout projectToolWindow;
    private ImageButton btnNewFile;
    private ImageButton btnNewFolder;
    private ImageButton btnRefreshProject;
    private ImageButton btnCollapseAll;

    private FrameLayout editorContainer;
    View noEditorPlaceholder;
    View welcomeView;
    private android.widget.TextView welcomeInstallStatus;
    private android.widget.ProgressBar welcomeInstallProgress;
    private com.google.android.material.button.MaterialButton btnWelcomeInstall;
    private View welcomeActions;
    private View welcomeStatusDot;
    private com.google.android.material.button.MaterialButton btnEditConfig;
    TabLayout tabLayout;
    private ImageButton newTabButton;
    private ImageButton btnSplitEditor;
    ImageButton btnRun;
    private ImageButton btnCloseProjectWindow;
    private ImageButton btnCloseBottomWindow;

    FrameLayout bottomToolWindow;
    private TabLayout bottomTabLayout;
    ViewPager2 bottomViewPager;
    BottomPanelAdapter bottomPanelAdapter;

    android.widget.TextView statusText;
    private android.widget.TextView statusPosition;
    private android.widget.TextView statusLsp;

    private View leftResizer;
    View bottomResizer;
    private int leftPanelWidthDp = 190;
    private float leftResizeStartX;
    private float leftResizeStartWidth;
    private long leftResizeDownTime;

    private final Handler autosaveHandler = new Handler(Looper.getMainLooper());
    private final Runnable autosaveRunnable = this::autoSaveModifiedFiles;


    androidx.recyclerview.widget.RecyclerView fileTreeRecyclerView;
    FileTreeAdapter fileTreeAdapter;
    private View projectSearchBar;
    private android.widget.EditText projectSearchInput;

    EditorFragment editorFragment;
    String currentEditorFile = "";
    private int lastStatusLine = -1;
    private int lastStatusColumn = -1;

    ProjectManager projectManager;
    ProjectIndexer projectIndexer;
    private com.larv.ide.infrastructure.performance.CacheManager cacheManager;
    private com.larv.ide.infrastructure.analysis.CompletionManager completionManager;
    private com.larv.ide.infrastructure.analysis.InspectionManager inspectionManager;
    private com.larv.ide.infrastructure.analysis.LanguageServerManager lspManager;
    private final List<com.larv.ide.infrastructure.model.Diagnostic> lspDiagnostics =
        new ArrayList<>();
    /** LSP diagnostics are per-file; keep every file, not just the last one. */
    private final Map<String, List<com.larv.ide.infrastructure.model.Diagnostic>>
        lspDiagnosticsByFile = new LinkedHashMap<>();
    private final List<com.larv.ide.infrastructure.model.Diagnostic> compilerDiagnostics =
        new ArrayList<>();
    private final List<com.larv.ide.infrastructure.model.Diagnostic> inspectionDiagnostics =
        new ArrayList<>();
    final com.larv.ide.infrastructure.concurrent.TaskScheduler taskScheduler =
        new com.larv.ide.infrastructure.concurrent.TaskScheduler(
            new com.larv.ide.infrastructure.concurrent.IOExecutor(1),
            new com.larv.ide.infrastructure.concurrent.CPUExecutor(1),
            new com.larv.ide.infrastructure.concurrent.CompilationExecutor());
    final com.larv.ide.infrastructure.concurrent.CompilationExecutor compilerExecutor =
        taskScheduler.compilation();
    final com.larv.ide.infrastructure.concurrent.CPUExecutor indexerExecutor =
        taskScheduler.cpu();
    Project currentProject;
    final List<OpenFile> openFiles = new ArrayList<>();
    final Map<String, OpenFile> openFilesByPath = new HashMap<>();
    /** Currently running embedded program, if any - killed by the Stop button. */
    String selectedDirectory = "";
    boolean leftWindowVisible = true;
    boolean bottomWindowVisible = true;
    boolean editorMaximized = false;
    boolean fullScreen = false;
    View menuBarView;
    View statusBarView;
    /** Set by Search Everywhere / Structure before an async file open. */
    String pendingRevealFile;
    int pendingRevealLine;



    RunController runController;
    ProjectActions projectActions;
    EditorTabsController editorTabs;
    MainMenuController menuController;
    FileTreeDragController fileTreeDrag;
    com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend embeddedBackend;
    SessionManager sessionManager;

    private androidx.activity.result.ActivityResultLauncher<String> exportZipLauncher;
    private androidx.activity.result.ActivityResultLauncher<String[]> importZipLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        applySelectedTheme();
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        com.larv.ide.ui.ImmersiveMode.apply(this);

        // SAF document pickers: export writes to a user-chosen file, import
        // reads a ZIP the user picks and extracts it into the projects folder.
        exportZipLauncher = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts
                .CreateDocument("application/zip"),
            uri -> {
                if (uri != null) exportProjectTo(uri);
            });
        importZipLauncher = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts
                .OpenDocument(),
            uri -> {
                if (uri != null) importProjectFrom(uri);
            });
        menuBarView = findViewById(R.id.menuBar);
        statusBarView = findViewById(R.id.statusBar);

        fileTreeDrag = new FileTreeDragController(this);
        initViews();
        initServices();
        projectActions = new ProjectActions(this);
        editorTabs = new EditorTabsController(this);
        menuController = new MainMenuController(this);
        projectActions.registerProjectCreator();
        setupListeners();
        checkPermissions();

        handleIntent(getIntent());
        restoreLastProject();
        showWelcome(currentProject == null);
        enforceRuntimeGate();
    }

    /** First-launch onboarding: languages and toolchains. Skippable. */
    private void maybeShowSetupWizard() {
        if (prefs == null) return;
        if (!prefs.getBoolean(
                com.larv.ide.infrastructure.setup.SetupConfig.PREF_SETUP_COMPLETE, false)) {
            startActivity(new Intent(this,
                com.larv.ide.ui.setup.SetupWizardActivity.class));
        }
    }

    private boolean runtimeGateShowing = false;
    /** True when the user dismissed this gate; suppresses the follow-up wizard. */
    private boolean runtimeGateSkipped = false;

    /**
     * The Linux runtime is MANDATORY: Larv Code has no built-in compilers, so
     * nothing can execute without it. Every launch with a missing runtime
     * blocks on this gate - Download, or Exit. The only exception is non-arm64
     * devices, where the runtime can never install (limited mode instead).
     */
    @SuppressLint("SetTextI18n")
    private void enforceRuntimeGate() {
        if (runtimeGateShowing) return;
        // A prefix without proot's dependencies only needs a small repair
        // instead of the full bootstrap download.
        boolean repair = com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime
            .bashFile(this).isFile();
        // "Later" only opts out of the initial download; a half-installed
        // runtime (the prefix is there but proot cannot launch) is broken and
        // must be repaired, otherwise every command fails with "Permission denied".
        if (prefs != null && prefs.getBoolean("runtimeGateDismissed", false) && !repair) return;
        if (com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime.isEmbeddedReady(this)) {
            maybeShowSetupWizard();
            return;
        }
        if (!com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime.isArm64()) {
            new AlertDialog.Builder(this)
                .setTitle("Device not supported")
                .setMessage("The Linux runtime needs arm64 - this device cannot install it. "
                    + "You can still browse and edit code, but Run is disabled.")
                .setPositiveButton("Continue in limited mode", null)
                .setCancelable(true)
                .show();
            return;
        }
        runtimeGateShowing = true;

        android.widget.LinearLayout root = new android.widget.LinearLayout(this);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = dp(24);
        root.setPadding(pad, dp(8), pad, dp(4));

        android.widget.TextView msg = new android.widget.TextView(this);
        msg.setText(repair
            ? "Finishing the Linux Environment setup (a few MB, one-time).\n\n"
                + "This repairs the proot binary and its libraries so commands and "
                + "toolchain installs stop failing with \"Permission denied\"."
            : "Larv Code cannot run any code without the Linux Environment "
                + "(~100-150 MB, one-time download, WiFi recommended).\n\n"
                + "Download it now to unlock Java, C/C++, Python and Node.js.");
        msg.setTextSize(14);
        msg.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        root.addView(msg);

        android.widget.ProgressBar progress = new android.widget.ProgressBar(this, null,
            android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        root.addView(progress);

        android.widget.TextView status = new android.widget.TextView(this);
        status.setTextSize(12);
        status.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        status.setPadding(0, dp(6), 0, 0);
        root.addView(status);

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(repair ? "Repairing Linux Environment…" : "Downloading Linux Environment…")
            .setView(wrapDialogView(root))
            // A repair cannot be skipped, but a first download can.
            .setCancelable(!repair)
            .create();

        // Button bar (shown only on error — download starts automatically).
        android.widget.LinearLayout buttons = new android.widget.LinearLayout(this);
        buttons.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(12), 0, 0);

        android.widget.Button downloadBtn = new android.widget.Button(this, null, 0);
        downloadBtn.setText("Retry");
        downloadBtn.setVisibility(View.GONE);
        downloadBtn.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        buttons.addView(downloadBtn);

        android.widget.Button laterBtn = new android.widget.Button(this, null, 0);
        laterBtn.setText("Later (limited mode)");
        laterBtn.setVisibility(View.GONE);
        laterBtn.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        buttons.addView(laterBtn);

        android.widget.Button exitBtn = new android.widget.Button(this, null, 0);
        exitBtn.setText("Exit app");
        exitBtn.setVisibility(View.GONE);
        exitBtn.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        buttons.addView(exitBtn);
        root.addView(buttons);

        // Auto-start download on first launch — no tap required. Show first so
        // progress/error callbacks always have a live dialog to talk to.
        dialog.show();
        postDownload(progress, status, downloadBtn, laterBtn, exitBtn, dialog, repair);
    }

    /** Auto-start prefix download so the user never has to tap a button. */
    private void postDownload(android.widget.ProgressBar progress,
                              android.widget.TextView status,
                              android.widget.Button downloadBtn,
                              android.widget.Button laterBtn,
                              android.widget.Button exitBtn,
                              AlertDialog dialog,
                              boolean repair) {
        boolean canSkip = !repair;
        runtimeGateSkipped = false;

        // The download keeps running inside the app process, so the user is
        // never trapped in this dialog: "Skip for now", Back and Exit all work
        // while it is in flight. Only a repair (a prefix that exists but is
        // broken) has to run to completion.
        downloadBtn.setVisibility(View.GONE);
        downloadBtn.setEnabled(false);
        laterBtn.setText("Skip for now");
        laterBtn.setVisibility(canSkip ? View.VISIBLE : View.GONE);
        laterBtn.setEnabled(canSkip);
        exitBtn.setVisibility(View.VISIBLE);
        exitBtn.setEnabled(true);

        laterBtn.setOnClickListener(v -> skipRuntimeGate(dialog));
        exitBtn.setOnClickListener(v -> finish());
        downloadBtn.setOnClickListener(v -> startEmbeddedInstall(
            progress, status, downloadBtn, dialog));

        if (canSkip) {
            // Back / outside-tap behaves exactly like "Skip for now".
            dialog.setOnCancelListener(d -> skipRuntimeGate(null));
        }

        startEmbeddedInstall(progress, status, downloadBtn, dialog);
    }

    /** Close the gate without waiting; an in-flight download may still finish. */
    private void skipRuntimeGate(AlertDialog dialog) {
        runtimeGateSkipped = true;
        runtimeGateShowing = false;
        if (prefs != null) {
            prefs.edit().putBoolean("runtimeGateDismissed", true).apply();
        }
        Toast.makeText(MainActivity.this,
            "Limited mode: Run stays disabled until the Linux Environment is installed.",
            Toast.LENGTH_LONG).show();
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }

    private void startEmbeddedInstall(android.widget.ProgressBar progress,
                                      android.widget.TextView status,
                                      android.widget.Button downloadBtn,
                                      AlertDialog dialog) {
        com.larv.ide.infrastructure.logging.AppLog.i("Runtime", "Linux environment install started");
        com.larv.ide.infrastructure.install.DownloadService
            .maybeOfferBackgroundExemption(this);
        downloadBtn.setEnabled(false);
        downloadBtn.setVisibility(View.GONE);
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(true);
        status.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        status.setText("Downloading Linux Environment…");
        embeddedBackend.installer().installAsync(
            prefs.getString("embeddedBootstrapUrl", null),
            new com.larv.ide.infrastructure.run.backend.embedded.PrefixInstaller.Listener() {
                @Override public void onProgress(String stage, int percent) {
                    runOnUiThread(() -> {
                        if (dialog != null && !dialog.isShowing()) return;
                        status.setText(stage);
                        if (percent > 0) {
                            progress.setIndeterminate(false);
                            progress.setProgress(Math.min(100, percent));
                        }
                    });
                }
                @Override public void onComplete() {
                    runOnUiThread(() -> {
                        com.larv.ide.infrastructure.logging.AppLog.i("Runtime",
                            "Linux environment installed");
                        runtimeGateShowing = false;
                        ProjectManager.setCppEnabled(true);
                        statusText.setText("Linux runtime ready");
                        Toast.makeText(MainActivity.this,
                            "Linux runtime ready", Toast.LENGTH_LONG).show();
                        if (dialog != null && dialog.isShowing()) dialog.dismiss();
                        refreshWelcomeRuntime();
                        // Never drag someone who picked "Skip for now" into setup.
                        if (!runtimeGateSkipped) maybeShowSetupWizard();
                    });
                }
                @Override public void onError(String message) {
                    com.larv.ide.infrastructure.logging.AppLog.e("Runtime",
                        "Linux environment install failed: " + message);
                    runOnUiThread(() -> {
                        if (dialog != null && !dialog.isShowing()) return;
                        progress.setVisibility(View.GONE);
                        status.setText("Download failed: " + message);
                        status.setTextColor(
                            ContextCompat.getColor(MainActivity.this, R.color.error));
                        downloadBtn.setVisibility(View.VISIBLE);
                        downloadBtn.setEnabled(true);
                        downloadBtn.setText("Retry");
                    });
                }
            });
    }

    /**
     * Reflects the mandatory Linux environment on the welcome page: ready,
     * required (with the download action) or unsupported.
     */
    private void refreshWelcomeRuntime() {
        if (welcomeInstallStatus == null) return;
        boolean ready =
            com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime
                .isEmbeddedReady(this);
        boolean arm64 =
            com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime.isArm64();
        if (ready) {
            welcomeInstallStatus.setText("Installed · ready");
            welcomeInstallStatus.setTextColor(ContextCompat.getColor(this, R.color.success));
            tintStatusDot(R.color.success);
            btnWelcomeInstall.setVisibility(View.GONE);
            welcomeInstallProgress.setVisibility(View.GONE);
            // Only now may the user start working: the runtime is mandatory.
            welcomeActions.setVisibility(View.VISIBLE);
        } else if (!arm64) {
            welcomeInstallStatus.setText("Not supported on this device (arm64 required)");
            welcomeInstallStatus.setTextColor(ContextCompat.getColor(this, R.color.error));
            tintStatusDot(R.color.error);
            btnWelcomeInstall.setVisibility(View.GONE);
            welcomeInstallProgress.setVisibility(View.GONE);
            welcomeActions.setVisibility(View.GONE);
        } else {
            welcomeInstallStatus.setText("Not installed · required");
            welcomeInstallStatus.setTextColor(ContextCompat.getColor(this, R.color.warning));
            tintStatusDot(R.color.warning);
            btnWelcomeInstall.setVisibility(View.VISIBLE);
            btnWelcomeInstall.setEnabled(true);
            btnWelcomeInstall.setText("Download Linux environment");
            welcomeActions.setVisibility(View.GONE);
        }
    }

    /**
     * larv_config files open read-only in the editor; the only way to change
     * them is the configuration dialog behind the Edit configuration button.
     */
    void applyConfigFileMode(String path) {
        boolean managed = path != null && !path.isEmpty()
            && com.larv.ide.infrastructure.projectconfig.ProjectConfigStore
                .isConfigFile(new File(path));
        if (editorFragment != null) editorFragment.setReadOnly(managed);
        if (btnEditConfig != null) {
            btnEditConfig.setVisibility(managed ? View.VISIBLE : View.GONE);
        }
    }

    private void editProjectConfiguration() {
        if (currentProject == null) return;
        File root = currentProject.getRootDir();
        com.larv.ide.ui.dialog.ProjectConfigDialog.show(this, root, () -> {
            syncLanguageServers();
            // Refresh the read-only view when the config file is open.
            String path = currentEditorFile;
            if (path != null && !path.isEmpty()
                && com.larv.ide.infrastructure.projectconfig.ProjectConfigStore
                    .isConfigFile(new File(path))) {
                projectManager.invalidateFileCache(path);
                reloadFileInEditor(new File(path));
            }
        });
    }

    /** Colors the small status dot next to the Linux environment state. */
    private void tintStatusDot(int colorRes) {
        if (welcomeStatusDot == null) return;
        welcomeStatusDot.setBackgroundTintList(
            android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(this, colorRes)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The runtime may have been installed while we were away (wizard,
        // Settings) - re-evaluate the C++ gate every return. If it was
        // removed, the mandatory gate re-appears.
        ProjectManager.setCppEnabled(
            com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime.isEmbeddedReady(this));
        enforceRuntimeGate();
        refreshWelcomeRuntime();
        refreshFilesChangedByAgent();
        if (fullScreen) {
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                getWindow(), getWindow().getDecorView());
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    /**
     * The Larv Agent edits files from its own screen. When the IDE comes back,
     * drop the stale file cache, refresh the tree and reload any open tab that
     * changed on disk. Tabs with unsaved edits are handled with a dialog
     * instead of being silently skipped (which used to lose the agent's work on
     * the next save).
     */
    private void refreshFilesChangedByAgent() {
        java.util.Set<String> changed =
            com.larv.ide.infrastructure.agent.AgentFileChanges.drain();
        if (changed.isEmpty()) return;

        // The agent writes straight to disk, bypassing FileIOManager, so its
        // cached content is stale and must be dropped before reading back.
        for (String path : changed) {
            projectManager.invalidateFileCache(path);
        }
        projectManager.refreshFileTree();

        java.util.Map<String, OpenFile> openByCanonical = new java.util.HashMap<>();
        for (OpenFile open : openFiles) {
            openByCanonical.put(canonicalPath(open.getFilePath()), open);
        }

        java.util.LinkedHashMap<OpenFile, java.io.File> conflicts =
            new java.util.LinkedHashMap<>();
        for (String path : changed) {
            java.io.File file = new java.io.File(path);
            if (!file.isFile()) continue;
            OpenFile open = openByCanonical.get(canonicalPath(path));
            if (open == null) continue;
            if (open.isModified()) {
                conflicts.put(open, file);
            } else {
                reloadFileFromDisk(open, file);
            }
        }
        if (!conflicts.isEmpty()) showAgentReloadConflict(conflicts);
    }

    private static String canonicalPath(String path) {
        try {
            return new java.io.File(path).getCanonicalPath();
        } catch (Exception e) {
            return path;
        }
    }

    private void reloadFileFromDisk(OpenFile open, java.io.File file) {
        String path = open.getFilePath();
        projectManager.readFile(file, new ProjectManager.OnFileReadCallback() {
            @Override public void onContent(String content) {
                runOnUiThread(() -> {
                    open.setContent(content);
                    open.setModified(false);
                    if (path.equals(currentEditorFile) && editorFragment != null) {
                        editorFragment.setContent(path, content);
                    }
                    editorTabs.updateTabModified(path, false);
                    if (projectIndexer != null) {
                        indexerExecutor.execute(() -> projectIndexer.indexFile(open));
                    }
                });
            }

            @Override public void onError(String error) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, error,
                    Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void showAgentReloadConflict(java.util.LinkedHashMap<OpenFile, java.io.File> conflicts) {
        StringBuilder names = new StringBuilder();
        for (java.io.File f : conflicts.values()) {
            names.append("\u2022 ").append(f.getName()).append('\n');
        }
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Changed by the agent")
            .setMessage("The agent edited these files, but you have unsaved edits "
                + "in the editor:\n\n" + names
                + "\nReloading discards your edits. Keeping them means your next "
                + "save overwrites the agent's changes.")
            .setPositiveButton("Reload from disk", (d, w) -> {
                for (java.util.Map.Entry<OpenFile, java.io.File> e : conflicts.entrySet()) {
                    reloadFileFromDisk(e.getKey(), e.getValue());
                }
            })
            .setNegativeButton("Keep my edits", null)
            .show();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Re-hide the navigation bar after dialogs, the keyboard or a task switch.
        if (hasFocus) com.larv.ide.ui.ImmersiveMode.apply(this);
    }

    // Hardware keyboards: IDE shortcuts are handled before the focused view,
    // except in the terminal, where the PTY must receive every key unchanged.
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (event.getAction() == android.view.KeyEvent.ACTION_DOWN
            && KeyboardShortcuts.handle(this, event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (fullScreen) {
            toggleFullScreen();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent != null && intent.hasExtra(com.larv.ide.ui.ProjectHomeActivity.EXTRA_PROJECT_PATH)) {
            String path = intent.getStringExtra(
                com.larv.ide.ui.ProjectHomeActivity.EXTRA_PROJECT_PATH);
            File dir = new File(path);
            if (dir.exists() && dir.isDirectory()) {
                projectManager.openProject(new Project(dir.getName(), dir.getAbsolutePath()));
            }
        }
        if (intent != null && intent.getData() != null) {
            Uri uri = intent.getData();
            String path = uri.getPath();
            if (path != null && path.endsWith(".java")) {
                File file = new File(path);
                if (file.exists()) {
                    openFileInEditor(file);
                }
            }
        }
    }

    // ---- Local history -----------------------------------------------------

    /** Browse and restore earlier versions of the current file. */
    void showLocalHistory() {
        final String path = currentEditorFile;
        if (path == null || path.isEmpty()) {
            Toast.makeText(this, "Open a file first", Toast.LENGTH_SHORT).show();
            return;
        }
        final File file = new File(path);
        new Thread(() -> {
            com.larv.ide.infrastructure.io.LocalHistory history =
                com.larv.ide.infrastructure.io.LocalHistory.get();
            final java.util.List<com.larv.ide.infrastructure.io.LocalHistory.Entry> entries =
                history == null ? java.util.Collections.emptyList() : history.entries(file);
            runOnUiThread(() -> showLocalHistoryDialog(file, entries));
        }, "local-history").start();
    }

    private void showLocalHistoryDialog(File file,
            java.util.List<com.larv.ide.infrastructure.io.LocalHistory.Entry> entries) {
        if (entries.isEmpty()) {
            Toast.makeText(this, "No earlier versions of this file yet",
                Toast.LENGTH_SHORT).show();
            return;
        }
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault());
        final String[] labels = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            com.larv.ide.infrastructure.io.LocalHistory.Entry entry = entries.get(i);
            labels[i] = format.format(new java.util.Date(entry.timestamp))
                + "  ·  " + Math.max(1, entry.size / 1024) + " KB";
        }
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Local history · " + file.getName())
            .setItems(labels, (dialog, which) ->
                confirmRestoreVersion(file, entries.get(which), labels[which]))
            .setNegativeButton("Close", null)
            .show();
    }

    private void confirmRestoreVersion(File file,
            com.larv.ide.infrastructure.io.LocalHistory.Entry entry, String label) {
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Restore this version?")
            .setMessage("Replace " + file.getName() + " with the version from " + label
                + "?\n\nThe current content is saved to history first, so you can undo this.")
            .setPositiveButton("Restore", (dialog, which) -> restoreVersion(file, entry))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void restoreVersion(File file,
            com.larv.ide.infrastructure.io.LocalHistory.Entry entry) {
        new Thread(() -> {
            // Snapshot what is there now so the restore itself can be undone.
            com.larv.ide.infrastructure.io.LocalHistory.recordQuietly(file);
            boolean restored =
                com.larv.ide.infrastructure.io.LocalHistory.get().restore(entry, file);
            String content = null;
            if (restored) {
                try {
                    content = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
                } catch (Exception ignored) {
                }
            }
            final boolean ok = restored && content != null;
            final String text = content;
            runOnUiThread(() -> {
                if (!ok) {
                    Toast.makeText(this, "Could not restore the version",
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                String path = file.getAbsolutePath();
                OpenFile open = findOpenFile(path);
                if (open != null) {
                    open.setContent(text);
                    open.setModified(false);
                }
                if (editorFragment != null && path.equals(currentEditorFile)) {
                    editorFragment.setContent(path, text);
                }
                updateTabModified(path, false);
                com.larv.ide.infrastructure.logging.AppLog.i("Project",
                    "Restored local history version of " + file.getName());
                Toast.makeText(this, "Version restored", Toast.LENGTH_SHORT).show();
            });
        }, "local-history-restore").start();
    }

    // ---- Project ZIP import / export ---------------------------------------

    /** Let the user pick a destination file and archive the open project. */
    void exportProjectZip() {
        Project project = currentProject;
        if (project == null) {
            Toast.makeText(this, "Open a project first", Toast.LENGTH_SHORT).show();
            return;
        }
        exportZipLauncher.launch(
            com.larv.ide.infrastructure.project.ProjectArchive
                .suggestedFileName(project.getRootDir()));
    }

    /** Let the user pick a ZIP, extract it next to the other projects, open it. */
    void importProjectZip() {
        if (projectManager == null) return;
        importZipLauncher.launch(new String[]{"application/zip", "application/octet-stream"});
    }

    private void exportProjectTo(Uri uri) {
        final Project project = currentProject;
        if (project == null) return;
        Toast.makeText(this, "Exporting project…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String error = null;
            try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new java.io.IOException("Cannot open the selected file");
                com.larv.ide.infrastructure.project.ProjectArchive.zip(
                    project.getRootDir(), out);
                com.larv.ide.infrastructure.logging.AppLog.i("Project",
                    "Exported " + project.getName() + " as ZIP");
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                com.larv.ide.infrastructure.logging.AppLog.e("Project",
                    "ZIP export failed: " + error);
            }
            final String message = error;
            runOnUiThread(() -> Toast.makeText(this, message == null
                ? "Project exported"
                : "Export failed: " + message, Toast.LENGTH_LONG).show());
        }, "zip-export").start();
    }

    private void importProjectFrom(Uri uri) {
        Toast.makeText(this, "Importing project…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File destination = null;
            String error = null;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new java.io.IOException("Cannot read the selected file");
                String name = archiveDisplayName(uri);
                if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                    name = name.substring(0, name.length() - 4);
                }
                destination = com.larv.ide.infrastructure.project.ProjectArchive
                    .uniqueDirectory(projectManager.getProjectsRootDir(), name);
                com.larv.ide.infrastructure.project.ProjectArchive.unzip(in, destination);
                com.larv.ide.infrastructure.logging.AppLog.i("Project",
                    "Imported ZIP into " + destination.getAbsolutePath());
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                com.larv.ide.infrastructure.logging.AppLog.e("Project",
                    "ZIP import failed: " + error);
                if (destination != null) deleteRecursively(destination);
            }
            final String message = error;
            final File imported = destination;
            runOnUiThread(() -> {
                if (message != null) {
                    Toast.makeText(this, "Import failed: " + message,
                        Toast.LENGTH_LONG).show();
                    return;
                }
                projectManager.openProject(
                    new Project(imported.getName(), imported.getAbsolutePath()));
                Toast.makeText(this, "Imported " + imported.getName(),
                    Toast.LENGTH_SHORT).show();
            });
        }, "zip-import").start();
    }

    private String archiveDisplayName(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver()
            .query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(
                    android.provider.OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.trim().isEmpty()) return name.trim();
                }
            }
        } catch (Exception ignored) {
        }
        return "imported";
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private void restoreLastProject() {
        if (prefs == null) return;
        String savedPath = prefs.getString(PREF_LAST_PROJECT, "");
        if (savedPath.isEmpty()) return;
        File dir = new File(savedPath);
        if (dir.exists() && dir.isDirectory()) {
            projectManager.openProject(new Project(dir.getName(), dir.getAbsolutePath()));
        }
    }

    private void initViews() {
        menuFile = findViewById(R.id.menuFile);
        menuEdit = findViewById(R.id.menuEdit);
        menuSearch = findViewById(R.id.menuSearch);
        menuView = findViewById(R.id.menuView);
        menuBuild = findViewById(R.id.menuBuild);
        menuSettings = findViewById(R.id.menuSettings);

        leftToolWindowContent = findViewById(R.id.leftToolWindowContent);
        projectToolWindow = findViewById(R.id.projectToolWindow);
        btnNewFile = findViewById(R.id.btnNewFile);
        btnNewFolder = findViewById(R.id.btnNewFolder);
        btnRefreshProject = findViewById(R.id.btnRefreshProject);
        btnCollapseAll = findViewById(R.id.btnCollapseAll);
        btnCloseProjectWindow = findViewById(R.id.btnCloseProjectWindow);
        leftResizer = findViewById(R.id.leftResizer);
        leftToolWindowContent.setClipToOutline(true);
        leftPanelWidthDp = prefs.getInt(PREF_LEFT_PANEL_WIDTH_DP, DEFAULT_LEFT_PANEL_WIDTH_DP);
        applyLeftPanelWidth(leftPanelWidthDp);

        editorContainer = findViewById(R.id.editorContainer);
        noEditorPlaceholder = findViewById(R.id.noEditorPlaceholder);
        welcomeView = findViewById(R.id.welcomeView);
        welcomeInstallStatus = findViewById(R.id.welcomeInstallStatus);
        welcomeInstallProgress = findViewById(R.id.welcomeInstallProgress);
        welcomeStatusDot = findViewById(R.id.welcomeStatusDot);
        btnWelcomeInstall = findViewById(R.id.btnWelcomeInstall);
        btnEditConfig = findViewById(R.id.btnEditConfig);
        btnEditConfig.setOnClickListener(v -> editProjectConfiguration());
        welcomeActions = findViewById(R.id.welcomeActions);
        btnWelcomeInstall.setOnClickListener(v -> startEmbeddedInstall(
            welcomeInstallProgress, welcomeInstallStatus, btnWelcomeInstall, null));
        refreshWelcomeRuntime();
        tabLayout = findViewById(R.id.tabLayout);
        newTabButton = findViewById(R.id.newTabButton);
        btnSplitEditor = findViewById(R.id.btnSplitEditor);
        btnRun = findViewById(R.id.btnRun);

        bottomToolWindow = findViewById(R.id.bottomToolWindow);
        bottomTabLayout = findViewById(R.id.bottomTabLayout);
        bottomViewPager = findViewById(R.id.bottomViewPager);
        btnCloseBottomWindow = findViewById(R.id.btnCloseBottomWindow);
        bottomResizer = findViewById(R.id.bottomResizer);

        statusText = findViewById(R.id.statusText);
        statusPosition = findViewById(R.id.statusPosition);
        statusLsp = findViewById(R.id.statusLsp);
        statusLsp.setOnClickListener(v -> {
            if (lspManager == null) return;
            com.larv.ide.ui.dialog.LspStatusDialog.show(this, lspManager, lspPolicyLine());
        });

        fileTreeRecyclerView = findViewById(R.id.fileTreeRecyclerView);
        projectSearchBar = findViewById(R.id.projectSearchBar);
        projectSearchInput = findViewById(R.id.projectSearchInput);
        fileTreeAdapter = new FileTreeAdapter(this, this);
        fileTreeRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        fileTreeRecyclerView.setAdapter(fileTreeAdapter);
        fileTreeDrag.setup();
        applyMenuBarGlass();
        applyGlassBackground();

        bottomPanelAdapter = new BottomPanelAdapter(this);
        bottomPanelAdapter.getStructureFragment().setListener(this::goToLineInEditor);
        bottomViewPager.setAdapter(bottomPanelAdapter);
        bottomViewPager.setOffscreenPageLimit(6);

        new TabLayoutMediator(bottomTabLayout, bottomViewPager, (tab, position) -> {
            String title;
            switch (position) {
                case 1: title = "Problems"; break;
                case 2: title = "Preview"; break;
                case 3: title = "Terminal"; break;
                case 4: title = "Structure"; break;
                case 5: title = "Downloads"; break;
                case 6: title = "Build"; break;
                default: title = getString(R.string.run_code); break;
            }
            tab.setText(title);
        }).attach();

        noEditorPlaceholder.setVisibility(View.VISIBLE);
    }

    private void initServices() {
        projectManager = new ProjectManager(getApplicationContext(), taskScheduler.io());
        projectManager.setListener(this);

        embeddedBackend = new com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend(
            getApplicationContext());
        PackageInstallManager.get(getApplicationContext()).setBackend(embeddedBackend);
        PackageInstallManager.get(getApplicationContext()).setJobStartedListener(job ->
            runOnUiThread(this::showDownloads));
        runController = new RunController(this);
        runController.setEmbeddedBackend(embeddedBackend);

        // Selecting the Terminal tab should start a shell, not leave the user
        // staring at a placeholder. Reuse the running session when there is one.
        bottomViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int position) {
                if (position != 3) return;
                com.larv.ide.ui.fragment.TerminalFragment terminal =
                    bottomPanelAdapter.getTerminalFragment();
                if (terminal.hasSession()) return;
                java.io.File workdir = currentProject != null
                    ? currentProject.getRootDir() : getFilesDir();
                terminal.openSession(workdir);
            }
        });
        ProjectManager.setCppEnabled(
            com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime.isEmbeddedReady(this));
        sessionManager = new SessionManager(new SessionManager.Host() {
            @Override public Project currentProject() { return currentProject; }
            @Override public java.util.List<OpenFile> openFiles() { return openFiles; }
            @Override public java.util.Map<String, OpenFile> filesByPath() { return openFilesByPath; }
            @Override public String activeFile() { return currentEditorFile; }
            @Override public EditorFragment editorFragment() { return editorFragment; }
            @Override public com.google.android.material.tabs.TabLayout tabLayout() { return tabLayout; }
            @Override public void ensureEditorFragment() { MainActivity.this.ensureEditorFragment(); }
            @Override public void hideEditorPlaceholders() {
                noEditorPlaceholder.setVisibility(View.GONE);
                welcomeView.setVisibility(View.GONE);
            }
            @Override public void switchToTab(int index) { switchToEditorTab(index); }
            @Override public ProjectManager projectManager() { return projectManager; }
            @Override public ProjectIndexer indexer() { return projectIndexer; }
            @Override public java.util.concurrent.ExecutorService executor() { return indexerExecutor; }
            @Override public void runOnUiThread(Runnable action) { MainActivity.this.runOnUiThread(action); }
        });
        projectIndexer = new ProjectIndexer();
        cacheManager = com.larv.ide.infrastructure.performance.CacheManager.create(getApplicationContext());
        completionManager = new com.larv.ide.infrastructure.analysis.CompletionManager(
            projectIndexer, indexerExecutor);
        inspectionManager = new com.larv.ide.infrastructure.analysis.InspectionManager(
            indexerExecutor);
        lspManager = new com.larv.ide.infrastructure.analysis.LanguageServerManager(
            getApplicationContext(), embeddedBackend);
        lspManager.setDiagnosticsCallback((file, list) -> {
            String key = file == null ? "" : file;
            if (list == null || list.isEmpty()) {
                lspDiagnosticsByFile.remove(key);
            } else {
                lspDiagnosticsByFile.put(key, new ArrayList<>(list));
            }
            lspDiagnostics.clear();
            for (List<com.larv.ide.infrastructure.model.Diagnostic> perFile
                    : lspDiagnosticsByFile.values()) {
                lspDiagnostics.addAll(perFile);
            }
            refreshProblems();
        });
        lspManager.setStatusCallback((lang, state, detail) -> runOnUiThread(() -> {
            if (com.larv.ide.infrastructure.analysis.LanguageServerManager.STATE_READY
                    .equals(state)) {
                statusText.setText(capitalize(lang) + " language server ready");
            } else if (com.larv.ide.infrastructure.analysis.LanguageServerManager.STATE_FAILED
                    .equals(state)) {
                statusText.setText(capitalize(lang) + " language server failed: "
                    + (detail == null ? "not installed?" : detail));
            }
            updateLspChip();
        }));
    }

    /** Small "LSP n" indicator in the status bar; tap for the full panel. */
    private void updateLspChip() {
        if (statusLsp == null || lspManager == null) return;
        int running = 0;
        int ready = 0;
        int listed = 0;
        for (com.larv.ide.infrastructure.analysis.LanguageServerManager.Status status
                : lspManager.statuses()) {
            listed++;
            if (status.running) running++;
            if (status.ready) ready++;
        }
        // Shown as soon as a server is enabled or running, so the panel can be
        // found even when nothing is attached yet.
        statusLsp.setVisibility(listed > 0 ? View.VISIBLE : View.GONE);
        String text;
        if (running == 0) text = "LSP 0";
        else if (running == ready) text = "LSP " + running;
        else text = "LSP " + ready + "/" + running;
        statusLsp.setText(text);
        statusLsp.setTextColor(ContextCompat.getColor(this,
            running > ready ? R.color.warning : R.color.text_secondary));
    }

    /** One line describing the project's LSP policy, shown in the status dialog. */
    private String lspPolicyLine() {
        if (currentProject == null) return "No project open";
        com.larv.ide.infrastructure.projectconfig.ProjectConfig config =
            com.larv.ide.infrastructure.projectconfig.ProjectConfigStore.load(
                currentProject.getRootDir());
        String pinned = config.lsp.servers.isEmpty()
            ? "none pinned" : "pinned: " + String.join(", ", config.lsp.servers);
        return "Project limit: " + config.effectiveMaxServers()
            + (config.effectiveMaxServers() == 1 ? " server" : " servers")
            + " · " + pinned;
    }

    private static String capitalize(String value) {
        if (value == null || value.isEmpty()) return "";
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupListeners() {
        btnNewFile.setOnClickListener(v -> {
            if (currentProject == null) {
                Toast.makeText(this, "Open a project first", Toast.LENGTH_SHORT).show();
            } else {
                projectActions.showNewFileDialog();
            }
        });
        btnNewFolder.setOnClickListener(v -> {
            if (currentProject == null) {
                Toast.makeText(this, "Open a project first", Toast.LENGTH_SHORT).show();
            } else {
                projectActions.showNewFolderDialog();
            }
        });
        btnRefreshProject.setOnClickListener(v -> projectManager.refreshFileTree());
        btnCollapseAll.setOnClickListener(v -> fileTreeAdapter.collapseAll());

        findViewById(R.id.btnProjectSearch).setOnClickListener(v -> {
            boolean show = projectSearchBar.getVisibility() != View.VISIBLE;
            projectSearchBar.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                projectSearchInput.requestFocus();
                android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(projectSearchInput,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            } else {
                projectSearchInput.setText("");
            }
        });
        findViewById(R.id.btnClearProjectSearch).setOnClickListener(v -> {
            projectSearchInput.setText("");
            projectSearchInput.requestFocus();
        });
        projectSearchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                fileTreeAdapter.setFilter(s.toString());
            }
        });
        findViewById(R.id.btnProjectSort).setOnClickListener(v -> {
            String mode = fileTreeAdapter.toggleSortMode();
            Toast.makeText(this, "Sort: " + mode, Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btnLocateFile).setOnClickListener(v -> highlightTreeFile(currentEditorFile));

        newTabButton.setOnClickListener(v -> {
            if (currentProject == null) {
                Toast.makeText(this, "Open a project first", Toast.LENGTH_SHORT).show();
            } else {
                projectActions.showNewFileDialog();
            }
        });
        btnSplitEditor.setOnClickListener(v -> toggleMaximizeEditor());
        btnRun.setOnClickListener(v -> compileAndRun());
        btnCloseProjectWindow.setOnClickListener(v -> closeLeftWindow());
        btnCloseBottomWindow.setOnClickListener(v -> closeBottomWindow());

        findViewById(R.id.btnWelcomeNewProject).setOnClickListener(v -> projectActions.startProjectCreator());
        findViewById(R.id.btnWelcomeOpenProject).setOnClickListener(v -> projectActions.showOpenProjectDialog());

        menuFile.setOnClickListener(v -> menuController.showMenuBarPopup(v, R.menu.menu_file, menuController::onMenuBarItemSelected, null));
        menuEdit.setOnClickListener(v -> menuController.showMenuBarPopup(v, R.menu.menu_edit, menuController::onMenuBarItemSelected, null));
        menuSearch.setOnClickListener(v -> menuController.showMenuBarPopup(v, R.menu.menu_search, menuController::onMenuBarItemSelected, null));
        menuView.setOnClickListener(v -> menuController.showMenuBarPopup(v, R.menu.menu_view, menuController::onMenuBarItemSelected,
            menuController::syncViewMenuState));
        menuBuild.setOnClickListener(v -> menuController.showMenuBarPopup(v, R.menu.menu_build, menuController::onMenuBarItemSelected, null));
        menuSettings.setOnClickListener(v -> menuController.showMenuBarPopup(v, R.menu.menu_settings, menuController::onMenuBarItemSelected, null));
        findViewById(R.id.btnFullscreenTerminal).setOnClickListener(v -> openFullscreenTerminal());
        findViewById(R.id.menuAgent).setOnClickListener(v -> {
            android.content.Intent agent = new android.content.Intent(this,
                com.larv.ide.ui.activity.AgentActivity.class);
            if (currentProject != null) {
                agent.putExtra(com.larv.ide.ui.activity.AgentActivity.EXTRA_PROJECT_PATH,
                    currentProject.getPath());
            }
            if (currentEditorFile != null && !currentEditorFile.isEmpty()) {
                agent.putExtra(com.larv.ide.ui.activity.AgentActivity.EXTRA_ACTIVE_FILE,
                    currentEditorFile);
            }
            startActivity(agent);
        });

        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                switchToEditorTab(tab.getPosition());
            }
            @Override
            public void onTabUnselected(TabLayout.Tab tab) {}
            @Override
            public void onTabReselected(TabLayout.Tab tab) {}
        });

        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                tab.view.setOnLongClickListener(v -> {
                    showTabCloseMenu(tab.getPosition(), v);
                    return true;
                });
            }
            @Override
            public void onTabUnselected(TabLayout.Tab tab) {}
            @Override
            public void onTabReselected(TabLayout.Tab tab) {}
        });

        leftResizer.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    leftResizeStartX = event.getRawX();
                    leftResizeStartWidth = leftToolWindowContent.getWidth();
                    leftResizeDownTime = System.currentTimeMillis();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int movedDp = pxToDp(event.getRawX() - leftResizeStartX);
                    applyLeftPanelWidth(pxToDp(leftResizeStartWidth) + movedDp);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    // A quick tap without movement resets to the default width.
                    if (System.currentTimeMillis() - leftResizeDownTime < 300
                        && Math.abs(event.getRawX() - leftResizeStartX) < dp(8)) {
                        leftPanelWidthDp = DEFAULT_LEFT_PANEL_WIDTH_DP;
                        applyLeftPanelWidth(leftPanelWidthDp);
                    } else {
                        leftPanelWidthDp = pxToDp(leftToolWindowContent.getWidth());
                    }
                    prefs.edit().putInt(PREF_LEFT_PANEL_WIDTH_DP, leftPanelWidthDp).apply();
                    return true;
                default:
                    return false;
            }
        });

        bottomResizer.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_MOVE) {
                float y = event.getRawY();
                int screenHeight = getResources().getDisplayMetrics().heightPixels;
                ViewGroup.LayoutParams params = bottomToolWindow.getLayoutParams();
                params.height = Math.max(100, Math.min(screenHeight / 2, screenHeight - (int) y));
                bottomToolWindow.setLayoutParams(params);
                return true;
            }
            return false;
        });
    }

    private void checkPermissions() {
        // Android 13+: notifications (including download progress) need a
        // runtime grant. Asked once; without it downloads still run.
        if (Build.VERSION.SDK_INT >= 33
            && ContextCompat.checkSelfPermission(this,
                "android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                new String[]{"android.permission.POST_NOTIFICATIONS"},
                REQUEST_NOTIFICATION_PERMISSION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE_PERMISSION);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_STORAGE_PERMISSION && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Storage permission granted", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Switch projects without losing work: flush dirty buffers to disk and
     * persist the OLD project's session BEFORE opening the new one.
     */
    void switchToProject(@NonNull Project project) {
        if (currentProject != null && !currentProject.getPath().equals(project.getPath())) {
            saveAllModifiedFilesSync();
            sessionManager.saveProjectNow(currentProject);
        }
        projectManager.openProject(project);
    }

    @Override
    public void onProjectOpened(@NonNull Project project) {
        currentProject = project;
        selectedDirectory = project.getPath();
        syncLanguageServers();
        if (prefs != null) {
            prefs.edit().putString(PREF_LAST_PROJECT, project.getPath()).apply();
        }
        closeAllOpenTabs();
        final boolean hadSession = sessionManager.hasSession(project);
        runOnUiThread(() -> {
            bottomToolWindow.setVisibility(editorMaximized ? View.GONE : View.VISIBLE);
            bottomWindowVisible = true;
            updateWindowTitle();
            showWelcomeStatus(true);
            showWelcome(false);
        });
        sessionManager.restore(project);
        // Open the creator-chosen entry first, else Main.java for fresh
        // projects - the user never lands on an empty editor.
        final String pendingEntry = projectActions.pendingEntryName;
        projectActions.pendingEntryName = null;
        if (pendingEntry != null && !pendingEntry.isEmpty()) {
            File entry = new File(project.getRootDir(), pendingEntry);
            if (entry.exists()) {
                runOnUiThread(() -> openFileInEditor(entry));
            }
        } else if (!hadSession) {
            File main = new File(project.getRootDir(), "Main.java");
            if (main.exists()) {
                runOnUiThread(() -> openFileInEditor(main));
            }
        }
        indexerExecutor.execute(() -> {
            ProjectRecognizer.Detection detection = ProjectRecognizer.detect(project.getRootDir(), "");
            if (!detection.languages.isEmpty()) {
                String joined = String.join(", ", detection.languages);
                runOnUiThread(() -> statusText.setText("Project: " + joined));
            }
            // Warm the symbol index in the background so the first completion
            // request in a freshly opened project does not scan every file.
            projectIndexer.indexProject(project.getRootDir());
            if (com.larv.ide.BuildConfig.DEBUG) {
                Log.d("LarvPerf", projectIndexer.performanceSnapshot());
            }
        });
    }

    @Override
    public void onProjectClosed() {
        if (currentProject != null) {
            saveAllModifiedFilesSync();
            sessionManager.saveProjectNow(currentProject);
        }
        currentProject = null;
        if (lspManager != null) {
            lspManager.stopAll();
            updateLspChip();
        }
        lspDiagnostics.clear();
        lspDiagnosticsByFile.clear();
        sessionManager.reset();
        if (projectIndexer != null) projectIndexer.cancelIndexing();
        openFiles.clear();
        openFilesByPath.clear();
        runController.cancelPendingChecks();
        if (editorFragment != null) {
            if (editorFragment.isAdded()) {
                getSupportFragmentManager().beginTransaction()
                    .remove(editorFragment)
                    .commitAllowingStateLoss();
            }
            editorFragment = null;
        }
        currentEditorFile = "";
        selectedDirectory = "";
        if (prefs != null) {
            prefs.edit().remove(PREF_LAST_PROJECT).apply();
        }
        runOnUiThread(() -> {
            bottomToolWindow.setVisibility(View.GONE);
            bottomWindowVisible = false;
            tabLayout.removeAllTabs();
            editorContainer.removeAllViews();
            noEditorPlaceholder.setVisibility(View.VISIBLE);
            updateWindowTitle();
            statusText.setText("No project");
            showWelcome(true);
        });
    }

    @Override
    public void onFileTreeUpdated(List<FileNode> rootNodes) {
        runOnUiThread(() -> {
            fileTreeAdapter.setRootNodes(rootNodes);
            fileTreeAdapter.expandPath(selectedDirectory);
        });
    }

    @Override
    public void onError(String message) {
        runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
    }

    /** Debounced from onContentChange; no inspection work between keystrokes. */
    void scheduleInspection(String file, String content, boolean immediate) {
        if (inspectionManager == null || file == null || file.isEmpty()) return;
        com.larv.ide.infrastructure.analysis.InspectionConfig config =
            com.larv.ide.infrastructure.analysis.InspectionConfig.from(prefs);
        if (!config.live) {
            inspectionDiagnostics.clear();
            refreshProblems();
            return;
        }
        com.larv.ide.infrastructure.analysis.InspectionManager.Callback callback = (resultFile, list) -> {
            // Drop results for a file that is no longer visible.
            if (!resultFile.equals(currentEditorFile)) return;
            inspectionDiagnostics.clear();
            inspectionDiagnostics.addAll(list);
            refreshProblems();
        };
        if (immediate) {
            inspectionManager.requestNow(file, content, config, callback);
        } else {
            inspectionManager.request(file, content, config, callback);
        }
    }

    /** Tell the language server that a document was saved to disk. */
    void notifyLanguageServerSaved(String filePath) {
        if (lspManager == null || filePath == null || filePath.isEmpty()) return;
        String lang = lspLangFor(filePath);
        if (lang != null) lspManager.save(lang, filePath);
    }

    /** Start/stop optional language servers and open the active file. */
    void syncLanguageServers() {
        if (lspManager == null) return;
        if (currentProject == null) {
            lspManager.stopAll();
            return;
        }
        File lspRoot = currentProject.getRootDir();
        lspManager.configure(prefs, lspRoot.getAbsolutePath());
        // The project's own config decides which servers may run: running
        // several on one project ruins performance on low-end devices.
        com.larv.ide.infrastructure.projectconfig.ProjectConfig projectConfig =
            com.larv.ide.infrastructure.projectconfig.ProjectConfigStore.load(lspRoot);
        lspManager.setProjectPolicy(projectConfig.lsp.servers,
            projectConfig.effectiveMaxServers());
        String lang = lspLangFor(currentEditorFile);
        lspManager.sync(lang);
        updateLspChip();
        if (lang == null || !lspManager.isProjectEnabled(lang)) return;
        OpenFile open = findOpenFile(currentEditorFile);
        if (open != null) lspManager.open(lang, currentEditorFile, open.getContent());
    }

    private static String lspLangFor(String file) {
        if (file == null) return null;
        return com.larv.ide.infrastructure.analysis.LspProvider.idForFile(
            new File(file).getName());
    }

    /** Merge compiler errors, inspections and LSP diagnostics into one list. */
    private void refreshProblems() {
        List<com.larv.ide.infrastructure.model.Diagnostic> merged =
            new ArrayList<>(compilerDiagnostics);
        List<com.larv.ide.infrastructure.model.Diagnostic> allExtra =
            new ArrayList<>(inspectionDiagnostics);
        allExtra.addAll(lspDiagnostics);
        for (com.larv.ide.infrastructure.model.Diagnostic d : allExtra) {
            boolean duplicate = false;
            for (com.larv.ide.infrastructure.model.Diagnostic existing : merged) {
                if (existing.getLine() == d.getLine()
                    && existing.getMessage().equals(d.getMessage())) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) merged.add(d);
        }
        final List<com.larv.ide.infrastructure.model.Diagnostic> result = merged;
        runOnUiThread(() -> {
            if (editorFragment != null) editorFragment.showDiagnostics(result);
            if (bottomPanelAdapter != null) {
                bottomPanelAdapter.getErrorsFragment().setErrors(result);
            }
        });
    }

    void setCompilerDiagnostics(List<com.larv.ide.infrastructure.model.Diagnostic> list) {
        compilerDiagnostics.clear();
        compilerDiagnostics.addAll(list);
        refreshProblems();
    }

    void clearProblems() {
        // Compiler and inspection results are stale after an edit; language
        // server diagnostics are kept because the server only republishes
        // them when the document changes.
        compilerDiagnostics.clear();
        inspectionDiagnostics.clear();
        if (inspectionManager != null) inspectionManager.cancelPending();
        refreshProblems();
    }

    @Override
    public void onFileClick(@NonNull FileNode node) {
        if (node.getType() == FileNode.Type.DIRECTORY) {
            selectedDirectory = node.getPath();
            fileTreeAdapter.toggleExpansion(node);
        } else if (node.getType() == FileNode.Type.FILE) {
            openFileInEditor(new File(node.getPath()));
        }
    }

    @Override
    public void onFileMoreClick(FileNode node, View anchor) {
        projectActions.showFileContextMenu(node, anchor);
    }

    public void onContentChange(String file, String content) {
        OpenFile openFile = findOpenFile(file);
        if (openFile != null) {
            boolean changed = !openFile.getContent().equals(content);
            boolean newlyModified = changed && !openFile.isModified();
            openFile.setContent(content);
            if (changed) {
                openFile.setModified(true);
                String fileName = fileNameOf(file);
                runOnUiThread(() -> {
                    if (newlyModified) {
                        // The tab already reads "* name" after the first edit.
                        updateTabModified(file, true);
                        statusText.setText("Updated: " + fileName);
                    }
                    scheduleRunActionState(file, content);
                    if (prefs.getBoolean("autosaveEnabled", true)) {
                        autosaveHandler.removeCallbacks(autosaveRunnable);
                        autosaveHandler.postDelayed(autosaveRunnable, 1000);
                    }
                    scheduleInspection(file, content, false);
                    if (bottomPanelAdapter != null) {
                        bottomPanelAdapter.getStructureFragment().setSource(file, content);
                    }
                    String lspLang = lspLangFor(file);
                    if (lspLang != null && lspManager != null) {
                        lspManager.change(lspLang, file, content);
                    }
                });
            }
        }
        sessionManager.scheduleSave();
    }

    private static String fileNameOf(String path) {
        int cut = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return cut >= 0 ? path.substring(cut + 1) : path;
    }

    @Override
    public void onCursorChange(int line, int column) {
        OpenFile openFile = findOpenFile(currentEditorFile);
        if (openFile != null) {
            openFile.setCursorLine(line);
            openFile.setCursorColumn(column);
        }
        if (lastStatusLine != line || lastStatusColumn != column) {
            lastStatusLine = line;
            lastStatusColumn = column;
            runOnUiThread(() -> statusPosition.setText("Ln " + line + ", Col " + column));
        }
    }

    @Override
    public void onCompletionsRequested(String file, int line, int column, String prefix,
                                       String memberOf, String currentContent, int requestId,
                                       @NonNull EditorFragment.CompletionCallback callback) {
        OpenFile openFile = findOpenFile(file);
        String content = currentContent != null
            ? currentContent
            : openFile != null ? openFile.getContent() : null;
        completionManager.request(file, line, column, prefix, memberOf, content, indexerItems -> {
            String lang = lspLangFor(file);
            // Same policy as diagnostics: the project allowlist (when it
            // pins something) then the global Settings toggles.
            if (lang == null || lspManager == null
                    || !lspManager.isProjectEnabled(lang)) {
                callback.onCompletions(indexerItems);
                return;
            }
            // The completion itself must not race an older didChange: push the
            // exact same snapshot to the server before asking it for items.
            lspManager.change(lang, file, content == null ? "" : content);
            lspManager.requestCompletions(lang, file, line, column, lspItems -> {
                if (lspItems.isEmpty()) {
                    callback.onCompletions(indexerItems);
                } else {
                    callback.onCompletions(mergeCompletions(indexerItems, lspItems));
                }
            });
        });
    }

    /** Server results first, then local index results not already present. */
    private static List<com.larv.ide.infrastructure.completion.CompletionItem> mergeCompletions(
            List<com.larv.ide.infrastructure.completion.CompletionItem> local,
            List<com.larv.ide.infrastructure.completion.CompletionItem> server) {
        List<com.larv.ide.infrastructure.completion.CompletionItem> merged =
            new ArrayList<>(server.size() + local.size());
        java.util.Set<String> labels = new java.util.HashSet<>();
        for (com.larv.ide.infrastructure.completion.CompletionItem item : server) {
            if (labels.add(item.getLabel())) merged.add(item);
            if (merged.size() >= 80) return merged;
        }
        for (com.larv.ide.infrastructure.completion.CompletionItem item : local) {
            if (labels.add(item.getLabel())) merged.add(item);
            if (merged.size() >= 80) return merged;
        }
        return merged;
    }

    @Override
    public String onImportCandidatesRequested(String className) {
        return projectIndexer.findImportCandidates(className);
    }

    private void applySelectedTheme() {
        switch (prefs.getString("appAccent", "blue")) {
            case "purple": setTheme(R.style.Theme_LarvIDE_AccentPurple); break;
            case "green": setTheme(R.style.Theme_LarvIDE_AccentGreen); break;
            case "orange": setTheme(R.style.Theme_LarvIDE_AccentOrange); break;
            case "pink": setTheme(R.style.Theme_LarvIDE_AccentPink); break;
            case "cyan": setTheme(R.style.Theme_LarvIDE_AccentCyan); break;
            case "blue":
            default: setTheme(R.style.Theme_LarvIDE_AccentBlue); break;
        }
    }

    /**
     * One continuous glass surface: the app canvas is accent-tinted at the top,
     * and the menu bar fades transparently into that same colour. Using the
     * same vertical axis avoids the hard seam the two separate gradients had.
     */
    private void applyMenuBarGlass() {
        View bar = findViewById(R.id.menuBar);
        if (bar == null) return;
        int accent = themeColorOrFallback(
            com.google.android.material.R.attr.colorPrimary, R.color.ide_accent);
        int base = ContextCompat.getColor(this, R.color.background);
        int top = mix(base, accent, 0.13f);
        int middle = mix(base, accent, 0.07f);
        int radius = dp(14);
        GradientDrawable glass = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{
                top,
                withAlpha(middle, 130),
                Color.TRANSPARENT
            });
        glass.setCornerRadii(new float[]{
            0, 0, 0, 0,
            radius, radius, radius, radius
        });
        // No stroke: any outline here reads as a hard border against the canvas.
        bar.setBackground(glass);
    }

    /**
     * Glassy app canvas behind the tool windows. Only the root background is
     * touched — the editor and file tree keep their own solid panel colours.
     */
    private void applyGlassBackground() {
        View root = findViewById(R.id.mainRoot);
        if (root == null) return;
        int accent = themeColorOrFallback(
            com.google.android.material.R.attr.colorPrimary, R.color.ide_accent);
        int base = ContextCompat.getColor(this, R.color.background);
        GradientDrawable glass = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{
                mix(base, accent, 0.09f),
                base,
                base
            });
        root.setBackground(glass);
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int mix(int base, int accent, float amount) {
        int r = Math.round(Color.red(base) * (1f - amount) + Color.red(accent) * amount);
        int g = Math.round(Color.green(base) * (1f - amount) + Color.green(accent) * amount);
        int b = Math.round(Color.blue(base) * (1f - amount) + Color.blue(accent) * amount);
        return Color.rgb(r, g, b);
    }

    private int themeColor(int attr) {
        if (attr == android.R.attr.colorPrimary
            && "custom".equals(prefs.getString("appAccent", "blue"))) {
            int c = prefs.getInt("customAccentColor", 0);
            if (c != 0) return c;
        }
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    private int themeColorOrFallback(int attr, int fallbackRes) {
        android.util.TypedValue tv = new android.util.TypedValue();
        if (getTheme().resolveAttribute(attr, tv, true)) {
            return tv.data;
        }
        return ContextCompat.getColor(this, fallbackRes);
    }

    /** Push saved prefs (font size, theme, etc.) to the live editor. Idempotent. */
    void applyPrefsToEditor() {
        if (editorFragment != null) {
            editorFragment.applyEditorSettings(
                prefs.getInt("editorFontSize", 14),
                prefs.getInt("editorTabSize", 4),
                prefs.getBoolean("editorLineNumbers", true),
                prefs.getBoolean("editorWordWrap", false),
                prefs.getBoolean("editorMinimap", false),
                prefs.getBoolean("editorIndentGuides", true),
                prefs.getBoolean("editorHighlightLine", true),
                prefs.getString("editorFontFamily", "jetbrains"));
            editorFragment.applyEditorTheme(prefs.getString("editorTheme", "islands-dark"));
        }
    }

    @Override
    public void onEditorReady() {
        if (editorFragment != null) {
            if (sessionManager.hasPendingCursorPositions()) {
                editorFragment.setCursorPositions(sessionManager.consumePendingCursorPositions());
            }
            applyPrefsToEditor();
        }
        if (!currentEditorFile.isEmpty()) {
            OpenFile openFile = findOpenFile(currentEditorFile);
            if (openFile != null && editorFragment != null) {
                editorFragment.setContent(currentEditorFile, openFile.getContent());
            }
        }
    }

    @Override
    public void onLspAction(String action) {
        if (action == null) return;
        switch (action) {
            case "definition": lspGoToDefinition(); break;
            case "references": lspFindReferences(); break;
            case "hover": lspQuickInfo(); break;
            case "symbols": lspDocumentSymbols(); break;
            case "rename": lspRenameSymbol(); break;
            default: break;
        }
    }

    void openFileInEditor(@NonNull File file) {
        editorTabs.openFileInEditor(file);
    }

    /** Reload an already-open (or closed) file whose disk content changed. */
    void reloadFileInEditor(@NonNull File file) {
        editorTabs.reloadFileInEditor(file);
    }

    /** Root of the open project, or null (public for fragments). */
    public File getCurrentProjectRoot() {
        return currentProject == null ? null : currentProject.getRootDir();
    }

    /** Runs a build task in the terminal tab and brings it to the front. */
    public void runBuildCommand(String command) {
        if (command == null || command.trim().isEmpty()) return;
        if (bottomToolWindow != null) {
            bottomToolWindow.setVisibility(View.VISIBLE);
            bottomWindowVisible = true;
        }
        if (bottomViewPager != null) bottomViewPager.setCurrentItem(3, true);
        if (bottomPanelAdapter == null) return;
        com.larv.ide.ui.fragment.TerminalFragment terminal =
            bottomPanelAdapter.getTerminalFragment();
        File workdir = currentProject == null ? null : currentProject.getRootDir();
        terminal.openSession(workdir);
        terminal.runInTerminal(command);
    }

    private void ensureEditorFragment() {
        editorTabs.ensureEditorFragment();
    }

    private void switchToEditorTab(int index) {
        editorTabs.switchToTab(index);
    }

    private void closeEditorTab(int index) {
        editorTabs.closeTab(index);
    }

    private void updateTabModified(String filePath, boolean modified) {
        editorTabs.updateTabModified(filePath, modified);
    }

    private int indexOfOpenFile(String filePath) {
        return editorTabs.indexOfOpenFile(filePath);
    }

    @Nullable
    OpenFile findOpenFile(String filePath) {
        return editorTabs.findOpenFile(filePath);
    }

    private void updateRunActionState(String filePath, String content) {
        runController.updateRunActionState(filePath, content);
    }

    private void scheduleRunActionState(String filePath, String content) {
        runController.scheduleRunActionState(filePath, content);
    }

    private void setRunEnabled(boolean enabled) {
        runController.setRunEnabled(enabled);
    }

    private void compileAndRun() {
        runController.compileAndRun();
    }

    private RunDispatcher.RunStreams openRunTerminal(String statusLine) {
        return runController.openRunTerminal(statusLine);
    }

    private void writeTerm(OutputStream out, String text) {
        runController.writeTerm(out, text);
    }

    private void closeTermStreams(OutputStream programOutputOut, OutputStream programInputOut) {
        runController.closeTermStreams(programOutputOut, programInputOut);
    }

    private void showTabCloseMenu(int index, View anchor) {
        editorTabs.showTabCloseMenu(index, anchor);
    }

    private void closeOtherTabs(int keepIndex) {
        editorTabs.closeOtherTabs(keepIndex);
    }

    private void closeAllTabs() {
        editorTabs.closeAllTabs();
    }

    void showSettingsDialog() {
        MainDialogs.showSettings(this, prefs,
            themeColorOrFallback(
                com.google.android.material.R.attr.colorPrimary, R.color.ide_accent),
            this::applyPrefsToEditor,
            this::recreate,
            () -> {
                OpenFile open = findOpenFile(currentEditorFile);
                if (open != null) scheduleInspection(currentEditorFile, open.getContent(), true);
            },
            this::syncLanguageServers);
    }

    private void showWelcomeStatus(boolean projectOpen) {
        statusText.setText(projectOpen ? "Ready" : "Ready");
    }

    private void saveCurrentFile() {
        editorTabs.saveCurrentFile();
    }

    private void saveAllFiles() {
        editorTabs.saveAllFiles();
    }

    private void autoSaveModifiedFiles() {
        editorTabs.autoSaveModifiedFiles();
    }

    void saveAllModifiedFilesSync() {
        editorTabs.saveAllModifiedFilesSync();
    }

    void saveAllModifiedFilesSyncQuiet() {
        editorTabs.saveAllModifiedFilesSyncQuiet();
    }

    protected void onStop() {
        super.onStop();
        autosaveHandler.removeCallbacks(autosaveRunnable);
        // Flush synchronously, but off the main thread so StrictMode (debug builds)
        // does not flag disk I/O and the UI thread is not the one touching disk.
        Thread flushThread = new Thread(() -> {
            editorTabs.saveAllModifiedFilesSyncQuiet();
            sessionManager.saveNowSync();
        }, "onstop-flush");
        flushThread.start();
        try {
            flushThread.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (com.larv.ide.BuildConfig.DEBUG && projectManager != null) {
            Log.d("LarvPerf", projectManager.performanceSnapshot());
        }
    }

    /** In-app Linux runtime setup: download Termux bootstrap (arm64, WiFi) - no external app. */
    void showEmbeddedSetupDialog() {
        MainDialogs.showEmbeddedSetup(this, embeddedBackend, prefs, statusText);
    }

    private java.util.List<com.larv.ide.infrastructure.model.Diagnostic> parseCompilerDiagnostics(String output) {
        return runController.parseCompilerDiagnostics(output);
    }

    private void stopRunningProcess() {
        runController.stopRunningProcess();
    }

    /** Opens the dedicated full-screen terminal (OpenCode and anything else). */
    void openFullscreenTerminal() {
        runController.openFullscreenTerminal();
    }

    private void openEmbeddedTerminal() {
        runController.openEmbeddedTerminal();
    }

    private void closeAllOpenTabs() {
        editorTabs.closeAllOpenTabs();
    }

    private void updateWindowTitle() {
        editorTabs.updateWindowTitle();
        TextView projectTitle = findViewById(R.id.projectTitle);
        if (projectTitle != null) {
            projectTitle.setText(currentProject != null
                ? currentProject.getName() : getString(R.string.project));
        }
    }

    /** Select and scroll the project tree to the file open in the editor. */
    void highlightTreeFile(String path) {
        if (path == null || path.isEmpty() || fileTreeAdapter == null) return;
        int position = fileTreeAdapter.revealPath(path);
        if (position >= 0) {
            fileTreeRecyclerView.scrollToPosition(position);
            fileTreeAdapter.setSelectedPath(path);
        }
    }

    private static void deleteRecursive(File f) {
        MainDialogs.deleteRecursive(f);
    }

    @NonNull
    private EditText createIdeInput(String hint) {
        return MainDialogs.createIdeInput(this, hint);
    }

    @NonNull
    private View wrapDialogView(View view) {
        return MainDialogs.wrapDialogView(this, view);
    }

    private int pxToDp(float px) {
        return Math.round(px / getResources().getDisplayMetrics().density);
    }

    /** Clamp and apply the project panel width (IntelliJ-style resizing). */
    private void applyLeftPanelWidth(int widthDp) {
        int screenWidthDp = Math.round(getResources().getDisplayMetrics().widthPixels
            / Math.max(1f, getResources().getDisplayMetrics().density));
        int maxDp = Math.max(180, Math.min(480, screenWidthDp - 220));
        int clamped = Math.max(140, Math.min(maxDp, widthDp));
        ViewGroup.LayoutParams params = leftToolWindowContent.getLayoutParams();
        if (params == null) return;
        params.width = dp(clamped);
        leftToolWindowContent.setLayoutParams(params);
    }

    private int dp(int v) {
        return MainDialogs.dp(this, v);
    }

    void showHelpDialog() {
        MainDialogs.showHelp(this);
    }

    void showAboutDialog() {
        MainDialogs.showAbout(this, themeColor(android.R.attr.colorPrimary));
    }

    void toggleLeftWindow() {
        leftWindowVisible = !leftWindowVisible;
        leftToolWindowContent.setVisibility(leftWindowVisible ? View.VISIBLE : View.GONE);
        leftResizer.setVisibility(leftWindowVisible ? View.VISIBLE : View.GONE);
    }

    private void closeLeftWindow() {
        leftWindowVisible = false;
        leftToolWindowContent.setVisibility(View.GONE);
        leftResizer.setVisibility(View.GONE);
    }

    void toggleBottomWindow() {
        bottomWindowVisible = !bottomWindowVisible;
        bottomToolWindow.setVisibility(bottomWindowVisible ? View.VISIBLE : View.GONE);
        bottomResizer.setVisibility(bottomWindowVisible ? View.VISIBLE : View.GONE);
    }

    /** Reveal the Build tasks tab (bottom panel, last tab). */
    void showBuildTasks() {
        if (editorMaximized) toggleMaximizeEditor();
        bottomWindowVisible = true;
        bottomToolWindow.setVisibility(View.VISIBLE);
        bottomResizer.setVisibility(View.VISIBLE);
        bottomViewPager.setCurrentItem(6, true);
    }

    /** Reveal the Downloads tab when an install starts in the background. */
    void showDownloads() {
        if (editorMaximized) toggleMaximizeEditor();
        bottomWindowVisible = true;
        bottomToolWindow.setVisibility(View.VISIBLE);
        bottomResizer.setVisibility(View.VISIBLE);
        bottomViewPager.setCurrentItem(5, true);
    }

    private void closeBottomWindow() {
        bottomWindowVisible = false;
        bottomToolWindow.setVisibility(View.GONE);
        bottomResizer.setVisibility(View.GONE);
    }

    private void showWelcome(boolean show) {
        welcomeView.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            noEditorPlaceholder.setVisibility(View.GONE);
        } else if (openFiles.isEmpty()) {
            noEditorPlaceholder.setVisibility(View.VISIBLE);
        }
    }

    void toggleMaximizeEditor() {
        editorMaximized = !editorMaximized;
        if (editorMaximized) {
            leftToolWindowContent.setVisibility(View.GONE);
            leftResizer.setVisibility(View.GONE);
            bottomToolWindow.setVisibility(View.GONE);
            bottomResizer.setVisibility(View.GONE);
            statusText.setText("Editor maximized");
        } else {
            leftToolWindowContent.setVisibility(leftWindowVisible ? View.VISIBLE : View.GONE);
            leftResizer.setVisibility(leftWindowVisible ? View.VISIBLE : View.GONE);
            bottomToolWindow.setVisibility(bottomWindowVisible ? View.VISIBLE : View.GONE);
            bottomResizer.setVisibility(bottomWindowVisible ? View.VISIBLE : View.GONE);
            statusText.setText("Layout restored");
        }
    }

    /** Immersive mode: hide system bars and the app's menu/status bars. */
    void toggleFullScreen() {
        fullScreen = !fullScreen;
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
            getWindow(), getWindow().getDecorView());
        if (fullScreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars());
            controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (menuBarView != null) menuBarView.setVisibility(View.GONE);
            if (statusBarView != null) statusBarView.setVisibility(View.GONE);
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars());
            if (menuBarView != null) menuBarView.setVisibility(View.VISIBLE);
            if (statusBarView != null) statusBarView.setVisibility(View.VISIBLE);
        }
        statusText.setText(fullScreen ? "Full screen — swipe to show system bars" : "Full screen off");
    }

    /** Search files, indexed symbols and common actions in one place. */
    void showSearchEverywhere() {
        List<com.larv.ide.ui.dialog.SearchEverywhereDialog.Action> actions =
            new ArrayList<>();
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Search in Project", () -> projectActions.showProjectSearchDialog()));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Find in Current File", () -> {
                if (editorFragment != null) editorFragment.execAction("find");
            }));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Save All", () -> editorTabs.saveAllFiles()));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "New File", () -> projectActions.showNewFileDialog()));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "New Folder", () -> projectActions.showNewFolderDialog()));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Run", () -> runController.compileAndRun()));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Compile", () -> runController.compileAndRun()));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Open Terminal", () -> runController.openEmbeddedTerminal()));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Packages…", this::showPackageBrowser));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Toggle Project Panel", this::toggleLeftWindow));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Toggle Bottom Panel", this::toggleBottomWindow));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Maximize Editor", this::toggleMaximizeEditor));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Full Screen", this::toggleFullScreen));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "Settings…", this::showSettingsDialog));
        actions.add(new com.larv.ide.ui.dialog.SearchEverywhereDialog.Action(
            "About", this::showAboutDialog));

        com.larv.ide.ui.dialog.SearchEverywhereDialog.show(this, projectIndexer,
            fileTreeAdapter.getAllFilePaths(), actions,
            new com.larv.ide.ui.dialog.SearchEverywhereDialog.Listener() {
                @Override public void onFileSelected(String path) {
                    openFileInEditor(new File(path));
                }

                @Override public void onSymbolSelected(String file, int line) {
                    goToLineInEditor(file, line);
                }
            });
    }

    /** Open a file (if needed) and place the caret on a 1-based line. */
    void goToLineInEditor(String file, int line) {
        if (file == null || file.isEmpty()) return;
        int target = Math.max(1, line);
        OpenFile open = findOpenFile(file);
        if (open != null) {
            int index = indexOfOpenFile(file);
            if (index >= 0) {
                if (!file.equals(currentEditorFile)) switchToEditorTab(index);
                if (editorFragment != null) editorFragment.revealLine(target);
            }
            return;
        }
        pendingRevealFile = file;
        pendingRevealLine = target;
        openFileInEditor(new File(file));
    }

    /** Called by the editor tab controller after a file's content is pushed. */
    void revealPendingLine(String filePath) {
        if (pendingRevealFile == null || !pendingRevealFile.equals(filePath)) return;
        int line = pendingRevealLine;
        pendingRevealFile = null;
        pendingRevealLine = 0;
        if (editorFragment != null) editorFragment.revealLine(Math.max(1, line));
    }

    void showPackageBrowser() {
        if (embeddedBackend == null) return;
        com.larv.ide.ui.dialog.PackageBrowserDialog.show(this, embeddedBackend);
    }

    void showDatabaseDialog() {
        MainDialogs.showDatabase(this);
    }

    /** Open Settings directly on the Language Servers (LSP) page. */
    void showLanguageServersDialog() {
        MainDialogs.showSettings(this, prefs,
            themeColorOrFallback(
                com.google.android.material.R.attr.colorPrimary, R.color.ide_accent),
            this::applyPrefsToEditor,
            this::recreate,
            () -> {
                OpenFile open = findOpenFile(currentEditorFile);
                if (open != null) scheduleInspection(currentEditorFile, open.getContent(), true);
            },
            this::syncLanguageServers,
            "lsp");
    }

    // ---------------------------------------------------------- LSP navigation

    void lspGoToDefinition() {
        requestLocations("Go to definition", true);
    }

    void lspFindReferences() {
        requestLocations("Find references", false);
    }

    private void requestLocations(String title, boolean definition) {
        String lang = requireLanguageServer();
        if (lang == null) return;
        final String file = currentEditorFile;
        final int line = Math.max(1, lastStatusLine);
        final int column = Math.max(1, lastStatusColumn);
        if (definition) {
            lspManager.requestDefinition(lang, file, line, column,
                locations -> showLocations(title, locations));
        } else {
            lspManager.requestReferences(lang, file, line, column,
                locations -> showLocations(title, locations));
        }
    }

    private void showLocations(String title,
                               java.util.List<com.larv.ide.infrastructure.analysis
                                   .LanguageServerManager.Location> locations) {
        runOnUiThread(() -> {
            if (locations == null || locations.isEmpty()) {
                Toast.makeText(this, "No results — is the language server ready?",
                    Toast.LENGTH_SHORT).show();
                return;
            }
            if (locations.size() == 1) {
                com.larv.ide.infrastructure.analysis.LanguageServerManager.Location loc =
                    locations.get(0);
                goToLineInEditor(loc.file, loc.line);
                return;
            }
            String[] labels = new String[locations.size()];
            for (int i = 0; i < locations.size(); i++) {
                com.larv.ide.infrastructure.analysis.LanguageServerManager.Location loc =
                    locations.get(i);
                labels[i] = new File(loc.file).getName() + "  : " + loc.line;
            }
            new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(labels, (d, which) -> {
                    com.larv.ide.infrastructure.analysis.LanguageServerManager.Location loc =
                        locations.get(which);
                    goToLineInEditor(loc.file, loc.line);
                })
                .setNegativeButton("Cancel", null)
                .show();
        });
    }

    void lspQuickInfo() {
        String lang = requireLanguageServer();
        if (lang == null) return;
        lspManager.requestHover(lang, currentEditorFile,
            Math.max(1, lastStatusLine), Math.max(1, lastStatusColumn), text -> {
                runOnUiThread(() -> {
                    String body = text == null ? "" : text.trim();
                    if (body.isEmpty()) {
                        Toast.makeText(this, "No quick info at the cursor",
                            Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("Quick info")
                        .setMessage(body)
                        .setPositiveButton("Close", null)
                        .show();
                });
            });
    }

    void lspDocumentSymbols() {
        String lang = requireLanguageServer();
        if (lang == null) return;
        lspManager.requestDocumentSymbols(lang, currentEditorFile, symbols -> runOnUiThread(() -> {
            if (symbols == null || symbols.isEmpty()) {
                Toast.makeText(this, "No symbols found", Toast.LENGTH_SHORT).show();
                return;
            }
            String[] labels = new String[symbols.size()];
            for (int i = 0; i < symbols.size(); i++) {
                com.larv.ide.infrastructure.analysis.LanguageServerManager.Symbol symbol =
                    symbols.get(i);
                String prefix = symbol.container == null || symbol.container.isEmpty()
                    ? "" : symbol.container + " · ";
                labels[i] = prefix + symbol.name + "    " + symbol.line;
            }
            new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Go to symbol")
                .setItems(labels, (d, which) ->
                    goToLineInEditor(currentEditorFile, symbols.get(which).line))
                .setNegativeButton("Cancel", null)
                .show();
        }));
    }

    void lspRenameSymbol() {
        String lang = requireLanguageServer();
        if (lang == null) return;
        final EditText input = MainDialogs.createIdeInput(this, "New name");
        new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Rename symbol")
            .setView(MainDialogs.wrapDialogView(this, input))
            .setPositiveButton("Rename", (d, w) -> {
                String newName = input.getText().toString().trim();
                if (newName.isEmpty()) {
                    Toast.makeText(this, "New name cannot be empty",
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                lspManager.requestRename(lang, currentEditorFile,
                    Math.max(1, lastStatusLine), Math.max(1, lastStatusColumn), newName,
                    (edits, error) -> {
                        if (error != null) {
                            runOnUiThread(() -> Toast.makeText(this,
                                "Rename failed: " + error, Toast.LENGTH_LONG).show());
                        } else if (edits == null || edits.isEmpty()) {
                            runOnUiThread(() -> Toast.makeText(this,
                                "Nothing to rename at the cursor",
                                Toast.LENGTH_SHORT).show());
                        } else {
                            applyRenameEdits(edits);
                        }
                    });
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private String requireLanguageServer() {
        if (currentEditorFile == null || currentEditorFile.isEmpty()) {
            Toast.makeText(this, "Open a file first", Toast.LENGTH_SHORT).show();
            return null;
        }
        String lang = lspLangFor(currentEditorFile);
        if (lang == null) {
            Toast.makeText(this, "No language server for this file type",
                Toast.LENGTH_SHORT).show();
            return null;
        }
        com.larv.ide.infrastructure.analysis.LspProvider provider =
            com.larv.ide.infrastructure.analysis.LspProvider.byId(lang);
        String title = provider != null ? provider.title : lang;
        if (!com.larv.ide.infrastructure.analysis.LanguageServerManager
                .isEnabled(prefs, lang)) {
            Toast.makeText(this, "Enable the " + title
                + " language server in Settings → Language Servers", Toast.LENGTH_LONG).show();
            return null;
        }
        if (lspManager == null || !lspManager.isReady(lang)) {
            Toast.makeText(this, title + " language server is not running. Install it from "
                + "Packages, then keep it enabled in Settings.", Toast.LENGTH_LONG).show();
            return null;
        }
        return lang;
    }

    /**
     * Ask the server for quick fixes at the cursor: simplification cleanups,
     * unused imports, redundant conditions and the like.
     */
    void lspQuickFix() {
        String lang = requireLanguageServer();
        if (lang == null) return;
        final int line = Math.max(1, lastStatusLine);
        final int column = Math.max(1, lastStatusColumn);
        java.util.List<com.larv.ide.infrastructure.model.Diagnostic> diagnostics =
            lspDiagnosticsByFile.get(currentEditorFile);
        lspManager.requestCodeActions(lang, currentEditorFile, line, column, line, column,
            diagnostics, (actions, error) -> runOnUiThread(() -> {
                if (error != null) {
                    Toast.makeText(this, "Quick fix failed: " + error,
                        Toast.LENGTH_LONG).show();
                    return;
                }
                if (actions == null || actions.isEmpty()) {
                    Toast.makeText(this, "No quick fixes at the cursor",
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                String[] titles = new String[actions.size()];
                for (int i = 0; i < actions.size(); i++) {
                    com.larv.ide.infrastructure.analysis.LanguageServerManager.CodeAction a =
                        actions.get(i);
                    titles[i] = a.kind == null || a.kind.isEmpty()
                        ? a.title : a.title;
                }
                new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("Quick fix / simplify")
                    .setItems(titles, (d, which) -> {
                        com.larv.ide.infrastructure.analysis.LanguageServerManager.CodeAction a =
                            actions.get(which);
                        if (!a.edits.isEmpty()) {
                            applyWorkspaceEdits(a.edits, "Quick fix applied");
                        } else if (a.command != null) {
                            lspManager.executeCommand(lang, a.command, a.commandArguments);
                            Toast.makeText(this, a.title, Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
            }));
    }

    /** Apply LSP WorkspaceEdit text edits to disk and the open editor. */
    private void applyRenameEdits(
            java.util.List<com.larv.ide.infrastructure.analysis
                .LanguageServerManager.TextEdit> edits) {
        applyWorkspaceEdits(edits, "Renamed");
    }

    private void applyWorkspaceEdits(
            java.util.List<com.larv.ide.infrastructure.analysis
                .LanguageServerManager.TextEdit> edits, String verb) {
        compilerExecutor.execute(() -> {
            java.util.Map<String, java.util.List<com.larv.ide.infrastructure.analysis
                .LanguageServerManager.TextEdit>> byFile = new java.util.LinkedHashMap<>();
            for (com.larv.ide.infrastructure.analysis.LanguageServerManager.TextEdit edit : edits) {
                byFile.computeIfAbsent(edit.file, k -> new java.util.ArrayList<>()).add(edit);
            }
            int changed = 0;
            for (java.util.Map.Entry<String, java.util.List<com.larv.ide.infrastructure.analysis
                    .LanguageServerManager.TextEdit>> entry : byFile.entrySet()) {
                String path = entry.getKey();
                OpenFile open = findOpenFile(path);
                try {
                    String original = open != null ? open.getContent()
                        : new String(java.nio.file.Files.readAllBytes(
                            new File(path).toPath()), "UTF-8");
                    String updated = applyTextEdits(original, entry.getValue());
                    if (updated.equals(original)) continue;
                    java.nio.file.Files.write(new File(path).toPath(),
                        updated.getBytes("UTF-8"));
                    changed++;
                    if (open != null) {
                        open.setContent(updated);
                        open.setModified(false);
                        final String finalUpdated = updated;
                        runOnUiThread(() -> {
                            if (path.equals(currentEditorFile) && editorFragment != null) {
                                editorFragment.setContent(path, finalUpdated);
                            }
                            updateTabModified(path, false);
                        });
                    }
                } catch (Exception ignored) {
                }
            }
            final int total = changed;
            runOnUiThread(() -> Toast.makeText(this,
                total == 0 ? "No changes applied" : verb + " in " + total + " file(s)",
                Toast.LENGTH_SHORT).show());
        });
    }

    private static String applyTextEdits(String content,
            java.util.List<com.larv.ide.infrastructure.analysis.LanguageServerManager.TextEdit> edits) {
        int[] lineStarts = new int[countLines(content)];
        lineStarts[0] = 0;
        int lineIndex = 1;
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) == '\n' && lineIndex < lineStarts.length) {
                lineStarts[lineIndex++] = i + 1;
            }
        }
        // Apply from the end so earlier offsets stay valid.
        java.util.List<com.larv.ide.infrastructure.analysis.LanguageServerManager.TextEdit> sorted =
            new java.util.ArrayList<>(edits);
        sorted.sort((a, b) -> {
            int oa = offsetOf(lineStarts, content.length(), a.startLine, a.startColumn);
            int ob = offsetOf(lineStarts, content.length(), b.startLine, b.startColumn);
            return Integer.compare(ob, oa);
        });
        StringBuilder sb = new StringBuilder(content);
        for (com.larv.ide.infrastructure.analysis.LanguageServerManager.TextEdit edit : sorted) {
            int start = offsetOf(lineStarts, content.length(), edit.startLine, edit.startColumn);
            int end = offsetOf(lineStarts, content.length(), edit.endLine, edit.endColumn);
            if (start < 0 || end < start || end > sb.length()) continue;
            sb.replace(start, end, edit.newText == null ? "" : edit.newText);
        }
        return sb.toString();
    }

    private static int countLines(String content) {
        int lines = 0;
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) == '\n') lines++;
        }
        return lines + 1;
    }

    private static int offsetOf(int[] lineStarts, int length, int line, int column) {
        int index = Math.max(0, line - 1);
        if (index >= lineStarts.length) return length;
        return Math.min(length, lineStarts[index] + Math.max(0, column - 1));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) {
            PackageInstallManager.get(getApplicationContext()).setJobStartedListener(null);
        }
        runController.cancelPendingChecks();
        taskScheduler.shutdown();
        if (completionManager != null) completionManager.cancelPending();
        if (inspectionManager != null) inspectionManager.cancelPending();
        if (lspManager != null) lspManager.stopAll();
        if (projectIndexer != null) {
            projectIndexer.clear();
        }
        if (cacheManager != null) cacheManager.clearAll();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (cacheManager == null) return;
        cacheManager.onTrimMemory(level);
        // Parse caches are the biggest disposable allocation on this screen;
        // symbol tables stay so completion never needs a cold scan.
        if (projectIndexer != null) projectIndexer.trimCaches();
    }
}
