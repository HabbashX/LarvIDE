package com.larv.ide.ui.setup;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.larv.ide.R;
import com.larv.ide.infrastructure.buildtools.BuildTool;
import com.larv.ide.infrastructure.install.PackageInstallManager;
import com.larv.ide.infrastructure.model.Project;
import com.larv.ide.infrastructure.project.ProjectManager;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedRuntime;
import com.larv.ide.infrastructure.setup.SetupConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * Designed project creator: name card, language chips with a live entry-file
 * preview, and a build-tool list that shows installed state and can install in
 * the background. "Empty" creates a bare folder with no entry file.
 */
public class ProjectCreatorActivity extends AppCompatActivity {

    public static final String EXTRA_PROJECT_PATH = "project_path";
    public static final String EXTRA_ENTRY_NAME = "entry_name";

    private static final String PREFS = "larv_ide";

    private TextInputLayout nameLayout;
    private TextInputEditText nameInput;
    private ChipGroup languageChips;
    private View buildToolCard;
    private TextView buildToolCount;
    private LinearLayout buildToolsBox;
    private LinearLayout buildStatusBox;
    private TextView languageDetailTitle;
    private TextView languageDetailText;
    private TextView buildStatus;
    private TextView installLog;
    private MaterialButton buildAction;
    private MaterialButton createButton;

    private ProjectManager projectManager;
    private EmbeddedLinuxBackend backend;
    private SharedPreferences prefs;

    private int accent;
    private SetupConfig.Language selectedLanguage;
    private BuildTool selectedTool;

    private final List<BuildTool> shownTools = new ArrayList<>();
    private final List<LinearLayout> toolRows = new ArrayList<>();
    private final List<RadioButton> toolRadios = new ArrayList<>();
    private final List<TextView> toolBadges = new ArrayList<>();

    private final PackageInstallManager.Listener downloadsListener = () -> {
        refreshToolBadges();
        refreshBuildStatus();
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        projectManager = new ProjectManager(getApplicationContext());
        backend = new EmbeddedLinuxBackend(getApplicationContext());
        PackageInstallManager.get(getApplicationContext()).setBackend(backend);

        setContentView(R.layout.activity_project_creator);
        accent = MaterialColors.getColor(this,
            com.google.android.material.R.attr.colorPrimary,
            ContextCompat.getColor(this, R.color.ide_accent));

        ImageView backButton = findViewById(R.id.backButton);
        backButton.setOnClickListener(v -> finish());

        nameLayout = findViewById(R.id.nameLayout);
        nameInput = findViewById(R.id.nameInput);
        languageChips = findViewById(R.id.languageChips);
        buildToolCard = findViewById(R.id.buildToolCard);
        buildToolCount = findViewById(R.id.buildToolCount);
        buildToolsBox = findViewById(R.id.buildTools);
        buildStatusBox = findViewById(R.id.buildStatusBox);
        languageDetailTitle = findViewById(R.id.languageDetailTitle);
        languageDetailText = findViewById(R.id.languageDetailText);
        buildStatus = findViewById(R.id.buildStatus);
        installLog = findViewById(R.id.installLog);
        buildAction = findViewById(R.id.buildAction);
        createButton = findViewById(R.id.createButton);

        createButton.setBackgroundTintList(ColorStateList.valueOf(accent));
        buildAction.setTextColor(accent);

        nameInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                if (nameLayout.getError() != null) nameLayout.setError(null);
            }
        });

        createButton.setOnClickListener(v -> createProject());

        MaterialButton cancelButton = findViewById(R.id.cancelButton);
        cancelButton.setOnClickListener(v -> finish());

        buildLanguageChips();
    }

    @Override
    protected void onStart() {
        super.onStart();
        PackageInstallManager.get(getApplicationContext()).addListener(downloadsListener);
        refreshToolBadges();
        refreshBuildStatus();
    }

    @Override
    protected void onStop() {
        PackageInstallManager.get(getApplicationContext()).removeListener(downloadsListener);
        super.onStop();
    }

    // ------------------------------------------------------------- languages

    private void buildLanguageChips() {
        languageChips.removeAllViews();
        addLanguageChip("Empty", null, false);
        for (SetupConfig.Language language : SetupConfig.Language.values()) {
            addLanguageChip(shortTitle(language), language,
                language == SetupConfig.Language.JAVA);
        }
        languageChips.setOnCheckedChangeListener((group, checkedId) -> {
            View checked = group.findViewById(checkedId);
            Object tag = checked != null ? checked.getTag() : null;
            selectedLanguage = tag instanceof SetupConfig.Language
                ? (SetupConfig.Language) tag : null;
            updateLanguageDetail();
            rebuildBuildTools();
        });
        selectedLanguage = SetupConfig.Language.JAVA;
        updateLanguageDetail();
        rebuildBuildTools();
    }

    private void addLanguageChip(String text, SetupConfig.Language language,
                                 boolean checked) {
        Chip chip = new Chip(this);
        chip.setId(View.generateViewId());
        chip.setText(text);
        chip.setTag(language);
        chip.setCheckable(true);
        chip.setChecked(checked);
        chip.setCheckedIconVisible(false);
        chip.setEnsureMinTouchTargetSize(false);
        chip.setChipMinHeight(dp(34));
        chip.setChipCornerRadius(dp(17));
        chip.setChipStrokeWidth(dp(1));
        chip.setTextSize(13);
        chip.setTypeface(null, Typeface.NORMAL);

        ColorStateList background = new ColorStateList(
            new int[][]{{android.R.attr.state_checked}, new int[]{}},
            new int[]{ColorUtils.setAlphaComponent(accent, 42),
                ContextCompat.getColor(this, R.color.dialog_background)});
        ColorStateList label = new ColorStateList(
            new int[][]{{android.R.attr.state_checked}, new int[]{}},
            new int[]{accent, ContextCompat.getColor(this, R.color.text_primary)});
        ColorStateList stroke = new ColorStateList(
            new int[][]{{android.R.attr.state_checked}, new int[]{}},
            new int[]{accent, ContextCompat.getColor(this, R.color.input_stroke)});

        chip.setChipBackgroundColor(background);
        chip.setTextColor(label);
        chip.setChipStrokeColor(stroke);
        languageChips.addView(chip);
    }

    private String shortTitle(SetupConfig.Language language) {
        switch (language) {
            case NODE: return "JavaScript";
            case HASKELL: return "Haskell";
            case SQL: return "SQL";
            default: return language.title;
        }
    }

    private void updateLanguageDetail() {
        if (selectedLanguage == null) {
            languageDetailTitle.setTextColor(
                ContextCompat.getColor(this, R.color.text_primary));
            languageDetailTitle.setText("Empty project");
            languageDetailText.setText(
                "No entry file and no toolchain. A clean folder you can fill yourself.");
            return;
        }
        languageDetailTitle.setTextColor(accent);
        languageDetailTitle.setText(SetupConfig.entryFileName(selectedLanguage)
            + "  ·  " + shortTitle(selectedLanguage));
        languageDetailText.setText(selectedLanguage.blurb);
    }

    // ------------------------------------------------------------ build tools

    private void rebuildBuildTools() {
        buildToolsBox.removeAllViews();
        shownTools.clear();
        toolRows.clear();
        toolRadios.clear();
        toolBadges.clear();
        selectedTool = null;

        if (selectedLanguage == null) {
            // Empty projects need no toolchain, so the whole card is hidden
            // instead of showing an empty "Choose a toolchain" section.
            buildToolCard.setVisibility(View.GONE);
            refreshBuildStatus();
            return;
        }
        buildToolCard.setVisibility(View.VISIBLE);

        List<BuildTool> tools = BuildTool.forLanguage(selectedLanguage);
        String language = shortTitle(selectedLanguage);
        buildToolCount.setText(tools.size() + (tools.size() == 1 ? " tool" : " tools")
            + " for " + language);
        TextView helper = findViewById(R.id.buildToolHelper);
        helper.setText("Only the tools that build " + language
            + " are listed. Installing is optional before you create the project.");

        for (BuildTool tool : tools) {
            addToolRow(tool);
        }
        if (!tools.isEmpty()) {
            selectTool(tools.get(0));
        } else {
            refreshBuildStatus();
        }
    }

    private void addToolRow(final BuildTool tool) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(8);
        row.setLayoutParams(rowLp);

        RadioButton radio = new RadioButton(this);
        radio.setButtonTintList(ColorStateList.valueOf(accent));
        radio.setClickable(false);
        radio.setFocusable(false);
        radio.setPadding(0, 0, 0, 0);
        LinearLayout.LayoutParams radioLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        radio.setLayoutParams(radioLp);
        row.addView(radio);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(this);
        title.setText(tool.title);
        title.setTextSize(14);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        texts.addView(title);

        TextView meta = new TextView(this);
        meta.setText(tool.buildFileName != null
            ? "Scaffolds " + tool.buildFileName
            : "No build file · " + String.join(", ", tool.packages));
        meta.setTextSize(10.5f);
        meta.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        meta.setPadding(0, dp(1), 0, 0);
        texts.addView(meta);
        row.addView(texts);

        TextView badge = new TextView(this);
        badge.setTextSize(9);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setLetterSpacing(0.06f);
        badge.setPadding(dp(7), dp(3), dp(7), dp(3));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.leftMargin = dp(8);
        badge.setLayoutParams(badgeLp);
        row.addView(badge);

        final int index = shownTools.size();
        shownTools.add(tool);
        toolRows.add(row);
        toolRadios.add(radio);
        toolBadges.add(badge);
        styleToolRow(row, false);
        styleToolBadge(badge, tool);
        row.setOnClickListener(v -> selectTool(shownTools.get(index)));

        buildToolsBox.addView(row);
    }

    private void styleToolRow(LinearLayout row, boolean selected) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(12));
        background.setColor(selected
            ? ColorUtils.setAlphaComponent(accent, 34)
            : ContextCompat.getColor(this, R.color.dialog_background));
        background.setStroke(dp(1), selected
            ? accent : ContextCompat.getColor(this, R.color.divider));
        row.setBackground(background);
    }

    private void styleToolBadge(TextView badge, BuildTool tool) {
        boolean installed = tool.isInstalled(prefs);
        boolean installing = isInstalling(tool);
        int color = installed
            ? ContextCompat.getColor(this, R.color.success)
            : installing ? ContextCompat.getColor(this, R.color.warning)
            : ContextCompat.getColor(this, R.color.text_disabled);
        badge.setText(installed ? "INSTALLED" : installing ? "INSTALLING" : "NOT INSTALLED");
        badge.setTextColor(color);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(6));
        background.setColor(ColorUtils.setAlphaComponent(color, 28));
        badge.setBackground(background);
    }

    private void refreshToolBadges() {
        for (int i = 0; i < shownTools.size() && i < toolBadges.size(); i++) {
            styleToolBadge(toolBadges.get(i), shownTools.get(i));
        }
    }

    private void selectTool(BuildTool tool) {
        selectedTool = tool;
        for (int i = 0; i < shownTools.size(); i++) {
            boolean selected = shownTools.get(i) == tool;
            if (i < toolRadios.size()) toolRadios.get(i).setChecked(selected);
            if (i < toolRows.size()) styleToolRow(toolRows.get(i), selected);
        }
        refreshBuildStatus();
    }

    private void refreshBuildStatus() {
        if (selectedLanguage == null || selectedTool == null) {
            applyStatus("No toolchain needed — you are creating an empty folder.",
                ContextCompat.getColor(this, R.color.text_secondary), null, false);
            return;
        }

        boolean runtimeReady = EmbeddedRuntime.isEmbeddedReady(this);
        boolean installing = isInstalling(selectedTool);
        boolean installed = selectedTool.isInstalled(prefs);

        if (!runtimeReady) {
            applyStatus(selectedTool.title + " needs the Linux runtime. You can create "
                + "the project now and install the runtime later from Settings → Linux Environment.",
                ContextCompat.getColor(this, R.color.warning), null, false);
        } else if (installing) {
            applyStatus("Installing " + selectedTool.title + " in the background. "
                + "You can create the project while it runs.",
                ContextCompat.getColor(this, R.color.warning), null, false);
        } else if (installed) {
            applyStatus(selectedTool.title + " is installed and ready."
                + (selectedTool.buildFileName != null
                    ? " The project will include " + selectedTool.buildFileName + "."
                    : ""),
                ContextCompat.getColor(this, R.color.success), null, false);
        } else {
            applyStatus(selectedTool.title + " is not installed. The sources will still be "
                + "created now; install the tool whenever you need it.",
                ContextCompat.getColor(this, R.color.text_secondary),
                selectedTool.installLabel(), true);
        }
    }

    private void applyStatus(String text, int color, String actionLabel,
                             boolean showAction) {
        buildStatus.setText(text);
        buildStatus.setTextColor(color);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(10));
        background.setColor(ColorUtils.blendARGB(
            ContextCompat.getColor(this, R.color.dialog_background), color, 0.10f));
        background.setStroke(dp(1), ColorUtils.blendARGB(
            ContextCompat.getColor(this, R.color.divider), color, 0.45f));
        buildStatusBox.setBackground(background);

        if (showAction && actionLabel != null) {
            buildAction.setVisibility(View.VISIBLE);
            buildAction.setEnabled(true);
            buildAction.setText(actionLabel);
            buildAction.setOnClickListener(v -> installTool(selectedTool));
        } else {
            buildAction.setVisibility(View.GONE);
        }
    }

    private boolean isInstalling(BuildTool tool) {
        for (PackageInstallManager.Job job : PackageInstallManager.get(this).jobs()) {
            if (job.isRunning() && job.getTitle().equals(tool.title)) return true;
        }
        return false;
    }

    private void installTool(BuildTool tool) {
        if (tool == null) return;
        if (!EmbeddedRuntime.isEmbeddedReady(this)) {
            Toast.makeText(this, "Download the Linux runtime first",
                Toast.LENGTH_SHORT).show();
            return;
        }
        buildAction.setEnabled(false);
        installLog.setVisibility(View.VISIBLE);
        installLog.append("$ " + tool.installLabel() + "\n");
        PackageInstallManager.get(this).enqueue(tool.title, tool.packages,
            tool.command, tool.flagKey, tool.verifyBinary);
        Toast.makeText(this, "Installing " + tool.title + " in the background",
            Toast.LENGTH_SHORT).show();
        refreshToolBadges();
        refreshBuildStatus();
    }

    // --------------------------------------------------------------- create

    private void createProject() {
        String name = nameInput.getText() == null
            ? "" : nameInput.getText().toString().trim();
        if (name.isEmpty()) {
            nameLayout.setError("Enter a project name");
            nameInput.requestFocus();
            return;
        }
        nameLayout.setError(null);

        final String entry = selectedLanguage == null
            ? null : SetupConfig.entryFileName(selectedLanguage);
        final BuildTool tool = selectedLanguage == null ? null : selectedTool;

        createButton.setEnabled(false);
        createButton.setText("Creating…");
        projectManager.createProject(name, entry, tool,
            new ProjectManager.OnProjectCreatedCallback() {
                @Override
                public void onCreated(Project project) {
                    runOnUiThread(() -> {
                        Intent data = new Intent();
                        data.putExtra(EXTRA_PROJECT_PATH, project.getPath());
                        data.putExtra(EXTRA_ENTRY_NAME, entry);
                        setResult(RESULT_OK, data);
                        finish();
                    });
                }

                @Override
                public void onError(String error) {
                    runOnUiThread(() -> {
                        createButton.setEnabled(true);
                        createButton.setText("Create project");
                        Toast.makeText(ProjectCreatorActivity.this, error,
                            Toast.LENGTH_LONG).show();
                    });
                }
            });
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
