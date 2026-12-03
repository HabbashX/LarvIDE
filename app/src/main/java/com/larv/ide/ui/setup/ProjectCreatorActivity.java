package com.larv.ide.ui.setup;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.larv.ide.R;
import com.larv.ide.infrastructure.build.BuildTool;
import com.larv.ide.infrastructure.install.PackageInstallManager;
import com.larv.ide.infrastructure.model.Project;
import com.larv.ide.infrastructure.project.ProjectManager;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime;
import com.larv.ide.infrastructure.setup.SetupConfig;

import java.util.List;

/**
 * Full-page project creator: name, language, and the build tool for that
 * language with its installed state and an inline install action.
 * "Empty" builds a bare folder with no entry file and no toolchain.
 * Returns {@code project_path} + {@code entry_name} to the caller.
 */
public class ProjectCreatorActivity extends AppCompatActivity {

    public static final String EXTRA_PROJECT_PATH = "project_path";
    public static final String EXTRA_ENTRY_NAME = "entry_name";

    private static final String PREFS = "larv_ide";

    private EditText nameInput;
    private RadioGroup languageGroup;
    private RadioGroup buildToolGroup;
    private TextView buildStatus;
    private Button buildAction;
    private Button createBtn;
    private TextView logView;

    private ProjectManager projectManager;
    private EmbeddedLinuxBackend backend;
    private SharedPreferences prefs;

    private BuildTool selectedTool;
    private final PackageInstallManager.Listener downloadsListener =
        this::refreshBuildStatus;

    /** Parallel to the radio order: null = Empty, then SetupConfig order. */
    private SetupConfig.Language languageAt(int index) {
        if (index <= 0) return null;
        SetupConfig.Language[] values = SetupConfig.Language.values();
        int i = index - 1;
        return i < values.length ? values[i] : null;
    }

    @SuppressLint("SetTextI18n")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        projectManager = new ProjectManager(getApplicationContext());
        backend = new EmbeddedLinuxBackend(getApplicationContext());
        PackageInstallManager.get(getApplicationContext()).setBackend(backend);

        ScrollView scroller = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, dp(16), pad, dp(16));
        scroller.addView(root);
        setContentView(scroller);
        root.setBackgroundColor(ContextCompat.getColor(this, R.color.background));

        TextView brand = new TextView(this);
        brand.setText("New Project");
        brand.setTextSize(22);
        brand.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        brand.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(brand);

        root.addView(sectionLabel("Project name"));
        nameInput = new EditText(this);
        nameInput.setHint("MyApp");
        nameInput.setSingleLine(true);
        nameInput.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        nameInput.setHintTextColor(ContextCompat.getColor(this, R.color.text_disabled));
        nameInput.setBackground(ContextCompat.getDrawable(this, R.drawable.edittext_ide));
        root.addView(nameInput);

        root.addView(sectionLabel("Language & scaffold"));
        languageGroup = new RadioGroup(this);
        languageGroup.setOrientation(RadioGroup.VERTICAL);
        root.addView(languageGroup);

        addLanguageRow("Empty project", "Bare folder — no entry file, no toolchain needed.", true);
        for (SetupConfig.Language lang : SetupConfig.Language.values()) {
            addLanguageRow(lang.title + "  (" + SetupConfig.entryFileName(lang) + ")",
                lang.blurb, false);
        }
        languageGroup.setOnCheckedChangeListener((g, id) -> rebuildBuildTools());

        root.addView(sectionLabel("Build tool"));
        buildToolGroup = new RadioGroup(this);
        buildToolGroup.setOrientation(RadioGroup.VERTICAL);
        root.addView(buildToolGroup);

        buildStatus = new TextView(this);
        buildStatus.setTextSize(13);
        buildStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        root.addView(buildStatus);

        buildAction = new Button(this, null, 0);
        buildAction.setTextSize(13);
        root.addView(buildAction);

        logView = new TextView(this);
        logView.setTextSize(12);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        logView.setVisibility(View.GONE);
        root.addView(logView);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(16), 0, 0);
        root.addView(buttons);

        Button cancel = new Button(this, null, 0);
        cancel.setText("Cancel");
        cancel.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cancel.setOnClickListener(v -> finish());
        buttons.addView(cancel);

        createBtn = new Button(this, null, 0);
        createBtn.setText("Create");
        createBtn.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        createBtn.setOnClickListener(v -> createProject());
        buttons.addView(createBtn);

        rebuildBuildTools();
    }

    @Override
    protected void onStart() {
        super.onStart();
        PackageInstallManager.get(getApplicationContext()).addListener(downloadsListener);
    }

    @Override
    protected void onStop() {
        PackageInstallManager.get(getApplicationContext()).removeListener(downloadsListener);
        super.onStop();
    }

    private void addLanguageRow(String title, String blurb, boolean checked) {
        RadioButton rb = new RadioButton(this);
        rb.setText(title + "\n" + blurb);
        rb.setTextSize(14);
        rb.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        rb.setChecked(checked);
        rb.setPadding(0, dp(6), 0, dp(6));
        languageGroup.addView(rb);
    }

    private SetupConfig.Language selectedLanguage() {
        int checkedId = languageGroup.getCheckedRadioButtonId();
        if (checkedId == -1) return null;
        View checked = languageGroup.findViewById(checkedId);
        int index = languageGroup.indexOfChild(checked);
        return languageAt(index);
    }

    /** Rebuild the tool list for the selected language, marking installed state. */
    private void rebuildBuildTools() {
        buildToolGroup.removeAllViews();
        selectedTool = null;
        SetupConfig.Language lang = selectedLanguage();
        if (lang == null) {
            buildStatus.setText("No build tool needed for an empty project.");
            buildStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            buildAction.setVisibility(View.GONE);
            createBtn.setEnabled(true);
            return;
        }

        List<BuildTool> tools = BuildTool.forLanguage(lang);
        for (int i = 0; i < tools.size(); i++) {
            BuildTool tool = tools.get(i);
            RadioButton rb = new RadioButton(this);
            boolean installed = tool.isInstalled(prefs);
            rb.setText(tool.title + (installed ? "  ·  installed ✓" : "  ·  not installed"));
            rb.setTextSize(14);
            rb.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
            rb.setChecked(i == 0);
            rb.setTag(tool);
            rb.setPadding(0, dp(4), 0, dp(4));
            buildToolGroup.addView(rb);
        }
        buildToolGroup.setOnCheckedChangeListener((g, id) -> {
            View checked = buildToolGroup.findViewById(id);
            selectedTool = checked != null ? (BuildTool) checked.getTag() : null;
            refreshBuildStatus();
        });
        selectedTool = tools.isEmpty() ? null : tools.get(0);
        refreshBuildStatus();
    }

    private void refreshBuildStatus() {
        SetupConfig.Language lang = selectedLanguage();
        if (lang == null || selectedTool == null) {
            buildStatus.setText("No build tool needed for an empty project.");
            buildStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            buildAction.setVisibility(View.GONE);
            createBtn.setEnabled(true);
            return;
        }
        boolean runtimeReady = EmbeddedRuntime.isEmbeddedReady(this);
        boolean installing = isInstalling(selectedTool);
        boolean installed = selectedTool.isInstalled(prefs);

        if (!runtimeReady) {
            buildStatus.setText(selectedTool.title + ": needs the Linux runtime first "
                + "(Settings → Linux Environment). You can still create the project now.");
            buildStatus.setTextColor(ContextCompat.getColor(this, R.color.warning));
            buildAction.setVisibility(View.GONE);
        } else if (installing) {
            buildStatus.setText(selectedTool.title + ": installing in the background — see Downloads.");
            buildStatus.setTextColor(ContextCompat.getColor(this, R.color.warning));
            buildAction.setVisibility(View.GONE);
        } else if (installed) {
            buildStatus.setText(selectedTool.title + ": installed ✓"
                + (selectedTool.buildFileName != null
                    ? "  ·  will scaffold " + selectedTool.buildFileName : ""));
            buildStatus.setTextColor(ContextCompat.getColor(this, R.color.success));
            buildAction.setVisibility(View.GONE);
        } else {
            buildStatus.setText(selectedTool.title + ": not installed. "
                + "You can create the sources now and install it later.");
            buildStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            buildAction.setVisibility(View.VISIBLE);
            buildAction.setEnabled(true);
            buildAction.setText(selectedTool.installLabel());
            buildAction.setOnClickListener(v -> installTool(selectedTool));
        }
        createBtn.setEnabled(true);
    }

    private boolean isInstalling(BuildTool tool) {
        for (PackageInstallManager.Job job : PackageInstallManager.get(this).jobs()) {
            if (job.isRunning() && job.getTitle().equals(tool.title)) return true;
        }
        return false;
    }

    private void installTool(BuildTool tool) {
        if (!EmbeddedRuntime.isEmbeddedReady(this)) {
            Toast.makeText(this, "Download the Linux runtime first",
                Toast.LENGTH_SHORT).show();
            return;
        }
        buildAction.setEnabled(false);
        logView.setVisibility(View.VISIBLE);
        logView.append("$ " + tool.installLabel() + "\n");
        PackageInstallManager.get(this).enqueue(tool.title, tool.packages,
            tool.command, tool.flagKey, tool.verifyBinary);
        Toast.makeText(this, "Installing " + tool.title + " in the background",
            Toast.LENGTH_SHORT).show();
        refreshBuildStatus();
    }

    private void createProject() {
        String name = nameInput.getText().toString().trim();
        if (name.isEmpty()) {
            Toast.makeText(this, "Project name cannot be empty", Toast.LENGTH_SHORT).show();
            return;
        }
        SetupConfig.Language lang = selectedLanguage();
        String entry = lang == null ? null : SetupConfig.entryFileName(lang);
        BuildTool tool = lang == null ? null : selectedTool;
        createBtn.setEnabled(false);
        projectManager.createProject(name, entry, tool,
            new ProjectManager.OnProjectCreatedCallback() {
                @Override
                public void onCreated(Project project) {
                    Intent data = new Intent();
                    data.putExtra(EXTRA_PROJECT_PATH, project.getPath());
                    data.putExtra(EXTRA_ENTRY_NAME, entry);
                    setResult(RESULT_OK, data);
                    finish();
                }
                @Override
                public void onError(String error) {
                    runOnUiThread(() -> {
                        createBtn.setEnabled(true);
                        Toast.makeText(ProjectCreatorActivity.this, error,
                            Toast.LENGTH_LONG).show();
                    });
                }
            });
    }

    private TextView sectionLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        label.setTextSize(12);
        label.setPadding(0, dp(14), 0, dp(4));
        return label;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
