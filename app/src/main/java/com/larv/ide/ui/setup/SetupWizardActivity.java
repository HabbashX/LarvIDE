package com.larv.ide.ui.setup;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.larv.ide.R;
import com.larv.ide.infrastructure.project.ProjectManager;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime;
import com.larv.ide.infrastructure.run.backend.embedded.PrefixInstaller;
import com.larv.ide.infrastructure.setup.SetupConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * First-launch setup: pick languages → download Linux runtime → install the
 * matching toolchains. Skippable at every step ("Later"); re-runnable from
 * Settings → Linux Environment. Language-pack fetch plugs into
 * {@link #fetchLanguagePacks(List)} (step 7 of the roadmap).
 */
public class SetupWizardActivity extends AppCompatActivity {

    private static final String PREFS = "larv_ide";

    private int step = 0;
    private LinearLayout stepHost;
    private TextView stepTitle;

    private final List<CheckBox> languageBoxes = new ArrayList<>();
    private EmbeddedLinuxBackend backend;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;

    /** Set by Skip/Finish so the install loop stops after the current package. */
    private volatile boolean installCancelled = false;

    // pkg writes output in many tiny chunks; coalescing them keeps the UI
    // responsive instead of posting one Runnable per chunk.
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final StringBuilder logBuffer = new StringBuilder();
    private TextView activeLog;
    private boolean logFlushScheduled = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Theme must match MainActivity accent handling (default blue is fine here).
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        backend = new EmbeddedLinuxBackend(getApplicationContext());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        float screenDp = getResources().getDisplayMetrics().widthPixels
            / Math.max(1f, getResources().getDisplayMetrics().density);
        int pad = dp(screenDp < 480 ? 12 : 20);
        root.setPadding(pad, dp(12), pad, dp(12));
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.background));

        TextView brand = new TextView(this);
        brand.setText("Larv Code setup");
        brand.setTextSize(22);
        brand.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        brand.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(brand);

        stepTitle = new TextView(this);
        stepTitle.setTextSize(13);
        stepTitle.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        stepTitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(stepTitle);

        // The step content can be taller than the screen in landscape or on
        // small phones, so it scrolls while the header stays fixed.
        ScrollView stepScroller = new ScrollView(this);
        stepScroller.setFillViewport(true);
        stepScroller.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        stepHost = new LinearLayout(this);
        stepHost.setOrientation(LinearLayout.VERTICAL);
        stepHost.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        stepScroller.addView(stepHost);
        root.addView(stepScroller);

        setContentView(root);
        showStep(0);
    }

    @Override
    protected void onDestroy() {
        // Let a package that is already installing finish: pkg writes to the
        // prefix and killing it mid-transaction corrupts the runtime. The loop
        // stops before the next package instead.
        installCancelled = true;
        flushLog();
        executor.shutdown();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ steps

    private void showStep(int s) {
        step = s;
        stepHost.removeAllViews();
        languageBoxes.clear();
        if (s == 0) {
            stepTitle.setText("Step 1 of 3 — what do you work in?");
            buildLanguageStep();
        } else if (s == 1) {
            stepTitle.setText("Step 2 of 3 — Linux runtime (one-time download)");
            buildRuntimeStep();
        } else {
            stepTitle.setText("Step 3 of 3 — install your toolchains");
            buildToolchainStep();
        }
    }

    private void buildLanguageStep() {
        TextView hint = new TextView(this);
        hint.setText("Larv Code installs only what you need. You can change this later in Settings.\n"
            + "Any other Termux package can be added from the Terminal with: pkg install <name>");
        hint.setTextSize(13);
        hint.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        hint.setPadding(0, 0, 0, dp(8));
        stepHost.addView(hint);

        CheckBox selectAll = new CheckBox(this);
        selectAll.setText("Select all supported languages");
        selectAll.setTextSize(14);
        selectAll.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        selectAll.setTypeface(null, android.graphics.Typeface.BOLD);
        selectAll.setPadding(0, dp(4), 0, dp(8));
        stepHost.addView(selectAll);

        // Guard so a programmatic update from one side does not echo back and
        // overwrite the other side's state.
        final boolean[] syncing = {false};
        selectAll.setOnCheckedChangeListener((button, checked) -> {
            if (syncing[0]) return;
            syncing[0] = true;
            for (CheckBox box : languageBoxes) box.setChecked(checked);
            syncing[0] = false;
        });

        List<SetupConfig.Language> stored = SetupConfig.parseStored(
            prefs.getStringSet(SetupConfig.PREF_SETUP_LANGUAGES, null));
        for (SetupConfig.Language lang : SetupConfig.Language.values()) {
            CheckBox box = new CheckBox(this);
            box.setText(lang.title + "\n" + lang.blurb);
            box.setTextSize(14);
            box.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
            box.setChecked(stored.isEmpty() || stored.contains(lang));
            box.setPadding(0, dp(6), 0, dp(6));
            stepHost.addView(box);
            languageBoxes.add(box);
            box.setOnCheckedChangeListener((button, checked) -> {
                if (syncing[0]) return;
                syncing[0] = true;
                selectAll.setChecked(allLanguagesChecked());
                syncing[0] = false;
            });
        }

        syncing[0] = true;
        selectAll.setChecked(allLanguagesChecked());
        syncing[0] = false;

        stepHost.addView(buttonRow(
            navButton("Later", v -> finish()),
            navButton("Continue", v -> {
                persistSelection();
                showStep(1);
            })));
    }

    private boolean allLanguagesChecked() {
        if (languageBoxes.isEmpty()) return false;
        for (CheckBox box : languageBoxes) {
            if (!box.isChecked()) return false;
        }
        return true;
    }

    private void buildRuntimeStep() {
        TextView info = new TextView(this);
        info.setTextSize(13);
        info.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        stepHost.addView(info);

        ProgressBar progress = new ProgressBar(this, null,
            android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        stepHost.addView(progress);

        Button action = navButton("Download (~100–150 MB, WiFi recommended)", null);
        stepHost.addView(action);
        stepHost.addView(buttonRow(
            navButton("Back", v -> showStep(0)),
            navButton("Skip", v -> showStep(2))));

        Runnable refresh = () -> {
            boolean ready = EmbeddedRuntime.isEmbeddedReady(this);
            boolean installing = backend.installer().isInstalling();
            if (ready) {
                info.setText("Linux runtime installed — ready.");
                info.setTextColor(ContextCompat.getColor(this, R.color.success));
                action.setText("Continue");
                action.setEnabled(true);
                action.setOnClickListener(v -> showStep(2));
            } else if (installing) {
                info.setText("Downloading…");
                action.setEnabled(false);
            } else if (!EmbeddedRuntime.isArm64()) {
                info.setText("Embedded Linux needs arm64 — this device is not supported.");
                info.setTextColor(ContextCompat.getColor(this, R.color.error));
                action.setEnabled(false);
            } else {
                info.setText("Runs Java, C/C++, Python and Node inside Larv Code — no other app needed.");
                action.setEnabled(true);
            }
        };
        refresh.run();

        action.setOnClickListener(v -> {
            action.setEnabled(false);
            progress.setVisibility(View.VISIBLE);
            progress.setIndeterminate(true);
            info.setText("Downloading…");
            backend.installer().installAsync(null, new PrefixInstaller.Listener() {
                @Override public void onProgress(String stage, int percent) {
                    info.setText(stage);
                    if (percent > 0) {
                        progress.setIndeterminate(false);
                        progress.setProgress(Math.min(100, percent));
                    }
                }
                @Override public void onComplete() {
                    ProjectManager.setCppEnabled(true);
                    Toast.makeText(SetupWizardActivity.this,
                        "Linux runtime ready", Toast.LENGTH_SHORT).show();
                    refresh.run();
                    progress.setVisibility(View.GONE);
                }
                @Override public void onError(String message) {
                    info.setText("Download failed: " + message);
                    info.setTextColor(ContextCompat.getColor(SetupWizardActivity.this,
                        R.color.error));
                    action.setEnabled(true);
                    progress.setVisibility(View.GONE);
                }
            });
        });
    }

    private void buildToolchainStep() {
        List<SetupConfig.Language> selected = selectedLanguages();
        Map<SetupConfig.Language, String> pkgs = SetupConfig.packagesFor(selected);

        ScrollView scroller = new ScrollView(this);
        TextView log = new TextView(this);
        log.setTextSize(12);
        log.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        scroller.addView(log);
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scroller.setLayoutParams(logLp);
        stepHost.addView(scroller);

        Button install = navButton(
            pkgs.isEmpty() ? "Nothing selected" : "Install " + pkgs.size() + " package(s)", null);
        install.setEnabled(!pkgs.isEmpty() && EmbeddedRuntime.isEmbeddedReady(this));
        stepHost.addView(install);
        if (!EmbeddedRuntime.isEmbeddedReady(this)) {
            log.setText("Linux runtime is not installed — go Back and download it first,\n"
                + "or Finish and install toolchains later from Languages.");
        }

        stepHost.addView(buttonRow(
            navButton("Back", v -> {
                // Stop before the next package; the current one finishes safely.
                installCancelled = true;
                showStep(1);
            }),
            navButton("Skip", v -> {
                installCancelled = true;
                completeSetup();
            }),
            navButton("Finish", v -> {
                installCancelled = true;
                completeSetup();
            })));

        install.setOnClickListener(v -> {
            install.setEnabled(false);
            installCancelled = false;
            resetLog(log);
            executor.execute(() -> {
                for (Map.Entry<SetupConfig.Language, String> e : pkgs.entrySet()) {
                    if (installCancelled) break;
                    String pkg = e.getValue();
                    appendLog(log, "$ install " + pkg + " (direct .deb download)\n");
                    try {
                        int exit = new com.larv.ide.infrastructure.run.backend.embedded.TermuxPackageInstaller(
                            this, backend)
                            .install(Arrays.asList(pkg), line -> appendLog(log, line));
                        if (exit == 0) {
                            prefs.edit().putBoolean(
                                SetupConfig.toolchainFlag(pkg), true).apply();
                        }
                        appendLog(log, (exit == 0 ? "✓ " : "✗ (exit " + exit + ") ")
                            + pkg + "\n\n");
                    } catch (Exception ex) {
                        appendLog(log, "✗ " + pkg + ": " + ex.getMessage() + "\n\n");
                    }
                }
                boolean cancelled = installCancelled;
                runOnUiThread(() -> {
                    appendLog(log, cancelled
                        ? "Stopped. Install the rest anytime from Languages.\n"
                        : "Done. You can re-install anytime from Languages.\n");
                    fetchLanguagePacks(selected);
                });
            });
        });
    }

    // ---------------------------------------------------------------- helpers

    private List<SetupConfig.Language> selectedLanguages() {
        if (!languageBoxes.isEmpty()) {
            List<SetupConfig.Language> out = new ArrayList<>();
            SetupConfig.Language[] values = SetupConfig.Language.values();
            for (int i = 0; i < languageBoxes.size() && i < values.length; i++) {
                if (languageBoxes.get(i).isChecked()) out.add(values[i]);
            }
            return out;
        }
        return SetupConfig.parseStored(
            prefs.getStringSet(SetupConfig.PREF_SETUP_LANGUAGES, null));
    }

    private void persistSelection() {
        prefs.edit().putStringSet(SetupConfig.PREF_SETUP_LANGUAGES,
            SetupConfig.storeNames(selectedLanguages())).apply();
    }

    private void completeSetup() {
        installCancelled = true;
        persistSelection();
        prefs.edit().putBoolean(SetupConfig.PREF_SETUP_COMPLETE, true).apply();
        // C++ templates unlock exactly when the runtime is usable.
        ProjectManager.setCppEnabled(EmbeddedRuntime.isEmbeddedReady(this));
        Toast.makeText(this, "Setup complete — happy coding!", Toast.LENGTH_SHORT).show();
        finish();
    }

    /** Step 7 hook: fetch Monaco language packs for the chosen languages. */
    private void fetchLanguagePacks(List<SetupConfig.Language> selected) {
        // TODO(step7): download pack JSON per language into files/langpacks/
        // and register via window.registerLanguagePack. Core 8 stay baked in.
    }

    /** Clears both the visible log and any text still queued for flush. */
    private void resetLog(TextView log) {
        synchronized (logBuffer) {
            logBuffer.setLength(0);
            activeLog = log;
        }
        log.setText("");
    }

    /**
     * Buffers output from pkg (which writes many small chunks) and flushes at
     * most every 80 ms, so the wizard stays responsive during downloads.
     */
    private void appendLog(TextView log, String text) {
        if (text == null || text.isEmpty()) return;
        synchronized (logBuffer) {
            logBuffer.append(text);
            activeLog = log;
            if (logFlushScheduled) return;
            logFlushScheduled = true;
        }
        uiHandler.postDelayed(this::flushLog, 80);
    }

    private void flushLog() {
        String chunk;
        TextView target;
        synchronized (logBuffer) {
            logFlushScheduled = false;
            if (logBuffer.length() == 0) return;
            chunk = logBuffer.toString();
            logBuffer.setLength(0);
            target = activeLog;
        }
        if (target != null) target.append(chunk);
    }

    private Button navButton(String text, View.OnClickListener l) {
        Button b = new Button(this, null, 0);
        b.setText(text);
        b.setTextSize(13);
        if (l != null) b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.gravity = Gravity.CENTER_VERTICAL;
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout buttonRow(View... views) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, 0);
        for (View v : views) row.addView(v);
        return row;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
