package com.larv.ide.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.larv.ide.R;
import com.larv.ide.infrastructure.analysis.LspProvider;
import com.larv.ide.infrastructure.projectconfig.ProjectConfig;
import com.larv.ide.infrastructure.projectconfig.ProjectConfigStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The only way to modify {@code larv_config/config.larvey}: a structured form
 * instead of free text. The file is read-only in the editor and the agent may
 * only change values of the fields defined here.
 */
public final class ProjectConfigDialog {

    private static final String[] LANGUAGES = {
        "", "java", "kotlin", "python", "javascript", "typescript", "cpp", "c",
        "html", "css", "sql", "go", "rust", "php", "ruby", "lua", "shell",
        "swift", "dart"
    };
    private static final String[] BUILD_TOOLS = {
        "none", "gradle", "maven", "make", "cmake", "npm", "cargo"
    };

    private ProjectConfigDialog() {
    }

    public static void show(Activity activity, File projectRoot, Runnable onSaved) {
        if (activity == null || projectRoot == null) return;
        ProjectConfig config = ProjectConfigStore.load(projectRoot);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        root.setPadding(pad, dp(activity, 6), pad, dp(activity, 4));

        // ------------------------------------------------------------ project
        root.addView(section(activity, "Project"));
        EditText name = field(activity, "Project name");
        name.setText(config.name);
        root.addView(label(activity, "Name"));
        root.addView(name);

        EditText author = field(activity, "Author");
        author.setText(config.author);
        root.addView(label(activity, "Author"));
        root.addView(author);

        Spinner language = spinner(activity, LANGUAGES);
        language.setSelection(Math.max(0, Arrays.asList(LANGUAGES).indexOf(config.language)));
        root.addView(label(activity, "Language"));
        root.addView(language);

        // -------------------------------------------------------------- build
        root.addView(section(activity, "Build"));
        Spinner buildTool = spinner(activity, BUILD_TOOLS);
        buildTool.setSelection(
            Math.max(0, Arrays.asList(BUILD_TOOLS).indexOf(config.build.tool)));
        root.addView(label(activity, "Build tool"));
        root.addView(buildTool);

        EditText entry = field(activity, "src/main/java/Main.java");
        entry.setText(config.build.entry);
        root.addView(label(activity, "Entry file"));
        root.addView(entry);

        // ------------------------------------------------------ language servers
        root.addView(section(activity, "Language servers"));
        root.addView(hint(activity, "Only these servers may run for this project. "
            + "More than one at a time can slow a low-end device, so keep the cap low."));

        ChipGroup chips = new ChipGroup(activity);
        chips.setSingleLine(false);
        for (LspProvider provider : LspProvider.all()) {
            Chip chip = new Chip(activity);
            chip.setText(provider.title);
            chip.setCheckable(true);
            chip.setChecked(config.allowsServer(provider.id));
            chip.setTag(provider.id);
            if (provider.heavy) chip.setHint("Heavy server");
            chips.addView(chip);
        }
        root.addView(chips);

        int[] maxServers = {Math.max(1, Math.min(4, config.effectiveMaxServers()))};
        LinearLayout limitRow = new LinearLayout(activity);
        limitRow.setOrientation(LinearLayout.HORIZONTAL);
        limitRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        limitRow.setPadding(0, dp(activity, 8), 0, 0);
        TextView value = new TextView(activity);
        value.setTextSize(13);
        value.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        value.setPadding(dp(activity, 12), 0, dp(activity, 12), 0);
        TextView minus = stepButton(activity, "\u2212");
        TextView plus = stepButton(activity, "+");
        Runnable renderValue = () -> value.setText(
            maxServers[0] + (maxServers[0] == 1 ? " server at a time" : " servers at a time"));
        renderValue.run();
        minus.setOnClickListener(v -> {
            maxServers[0] = Math.max(1, maxServers[0] - 1);
            renderValue.run();
        });
        plus.setOnClickListener(v -> {
            maxServers[0] = Math.min(4, maxServers[0] + 1);
            renderValue.run();
        });
        limitRow.addView(minus);
        limitRow.addView(value);
        limitRow.addView(plus);
        root.addView(limitRow);

        // ---------------------------------------------------------------- run
        root.addView(section(activity, "Run"));
        EditText args = field(activity, "One argument per line");
        args.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        args.setMinLines(2);
        args.setText(join(config.run.args));
        root.addView(label(activity, "Arguments"));
        root.addView(args);

        EditText packages = field(activity, "One Termux package per line");
        packages.setInputType(
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        packages.setMinLines(2);
        packages.setText(join(config.run.packages));
        root.addView(label(activity, "Expected packages"));
        root.addView(packages);

        // Pin the project language's server when nothing is selected yet.
        language.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent,
                                                 android.view.View view, int position, long id) {
                boolean any = false;
                for (int i = 0; i < chips.getChildCount(); i++) {
                    Chip chip = (Chip) chips.getChildAt(i);
                    if (chip.isChecked()) {
                        any = true;
                        break;
                    }
                }
                if (any) return;
                String server = ProjectConfigStore.serverForLanguage(LANGUAGES[position]);
                if (server == null) return;
                for (int i = 0; i < chips.getChildCount(); i++) {
                    Chip chip = (Chip) chips.getChildAt(i);
                    if (server.equals(chip.getTag())) chip.setChecked(true);
                }
            }

            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(root);

        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle("Project configuration")
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            List<String> servers = new ArrayList<>();
            for (int i = 0; i < chips.getChildCount(); i++) {
                Chip chip = (Chip) chips.getChildAt(i);
                if (chip.isChecked()) servers.add((String) chip.getTag());
            }
            ProjectConfig updated = ProjectConfigStore.load(projectRoot);
            updated.name = name.getText().toString().trim().isEmpty()
                ? projectRoot.getName() : name.getText().toString().trim();
            updated.author = author.getText().toString().trim();
            updated.language = LANGUAGES[language.getSelectedItemPosition()];
            updated.build.tool = BUILD_TOOLS[buildTool.getSelectedItemPosition()];
            updated.build.entry = entry.getText().toString().trim();
            updated.lsp.servers = servers;
            updated.lsp.maxServers = maxServers[0];
            updated.run.args = lines(args.getText().toString());
            updated.run.packages = lines(packages.getText().toString());
            if (ProjectConfigStore.save(projectRoot, updated)) {
                Toast.makeText(activity, "Project configuration saved",
                    Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                if (onSaved != null) onSaved.run();
            } else {
                Toast.makeText(activity,
                    "Could not save the configuration, see Logs", Toast.LENGTH_LONG).show();
            }
        });
    }

    // ------------------------------------------------------------------ helpers

    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\\r?\\n")) {
            String value = line.trim();
            if (!value.isEmpty()) out.add(value);
        }
        return out;
    }

    private static String join(List<String> values) {
        return values == null ? "" : String.join("\n", values);
    }

    private static TextView section(Activity activity, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(13);
        view.setTypeface(null, android.graphics.Typeface.BOLD);
        view.setTextColor(ContextCompat.getColor(activity, R.color.agent_accent));
        view.setPadding(0, dp(activity, 16), 0, dp(activity, 4));
        return view;
    }

    private static TextView label(Activity activity, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(11);
        view.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        view.setPadding(0, dp(activity, 8), 0, dp(activity, 2));
        return view;
    }

    private static TextView hint(Activity activity, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(11);
        view.setTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        view.setPadding(0, 0, 0, dp(activity, 4));
        return view;
    }

    private static EditText field(Activity activity, String hint) {
        EditText input = new EditText(activity);
        input.setHint(hint);
        input.setTextSize(13);
        input.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        input.setHintTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        input.setBackground(ContextCompat.getDrawable(activity, R.drawable.edittext_ide));
        int p = dp(activity, 10);
        input.setPadding(p, p, p, p);
        return input;
    }

    private static Spinner spinner(Activity activity, String[] values) {
        Spinner spinner = new Spinner(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity,
            android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        return spinner;
    }

    private static TextView stepButton(Activity activity, String text) {
        TextView button = new TextView(activity);
        button.setText(text);
        button.setTextSize(16);
        button.setTextColor(ContextCompat.getColor(activity, R.color.agent_accent));
        button.setBackground(ContextCompat.getDrawable(activity, R.drawable.bg_welcome_chip));
        int p = dp(activity, 10);
        button.setPadding(p, 0, p, 0);
        return button;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
