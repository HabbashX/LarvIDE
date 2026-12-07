package com.larv.ide.ui.dialog;

import android.app.Activity;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.larv.ide.R;
import com.larv.ide.infrastructure.agent.AgentConfig;
import com.larv.ide.infrastructure.agent.AgentModelCatalog;
import com.larv.ide.infrastructure.agent.AgentProvider;
import com.larv.ide.infrastructure.agent.TokenEstimator;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Provider, endpoint, key and model for the Larv Agent.
 *
 * <p>The model list is fetched from the provider automatically and the
 * context window is derived from it - there is deliberately no manual
 * context-size field.
 */
public final class AgentSettingsDialog {

    private final Activity activity;
    private final AgentConfig config;
    private final Runnable onSaved;
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private List<AgentModelCatalog.ModelInfo> catalog = new ArrayList<>();
    private Spinner providerSpinner;
    private EditText baseUrlField;
    private EditText modelField;
    private EditText apiKeyField;
    private TextView modelHint;
    private TextView contextInfo;
    private android.widget.CheckBox confirmCommandsField;
    private android.widget.CheckBox reviewEditsField;
    private AlertDialog dialog;
    private AgentProvider lastProvider;

    private AgentSettingsDialog(Activity activity, AgentConfig config, Runnable onSaved) {
        this.activity = activity;
        this.config = config;
        this.onSaved = onSaved;
    }

    public static void show(Activity activity, AgentConfig config, Runnable onSaved) {
        new AgentSettingsDialog(activity, config, onSaved).open();
    }

    private void open() {
        int pad = dp(20);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, dp(8), pad, pad);

        providerSpinner = new Spinner(activity);
        ArrayAdapter<String> providerAdapter = new ArrayAdapter<>(activity,
            android.R.layout.simple_spinner_item, providerNames());
        providerAdapter.setDropDownViewResource(
            android.R.layout.simple_spinner_dropdown_item);
        providerSpinner.setAdapter(providerAdapter);
        providerSpinner.setSelection(indexOf(config.provider));

        baseUrlField = field("https://api.openai.com/v1", config.baseUrl,
            InputType.TYPE_TEXT_VARIATION_URI);
        modelField = field("gpt-4o-mini", config.model, InputType.TYPE_CLASS_TEXT);
        apiKeyField = field("sk-…", config.apiKey,
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        modelHint = new TextView(activity);
        modelHint.setTextSize(11);
        modelHint.setTextColor(ContextCompat.getColor(activity, R.color.agent_accent));
        modelHint.setPadding(0, dp(2), 0, dp(6));
        modelHint.setOnClickListener(v -> {
            if (catalog.isEmpty()) {
                fetchModels(true);
            } else {
                showModelPicker();
            }
        });

        contextInfo = new TextView(activity);
        contextInfo.setTextSize(11);
        contextInfo.setTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        contextInfo.setPadding(0, 0, 0, dp(8));

        root.addView(label("Provider"));
        root.addView(providerSpinner);
        root.addView(label("Base URL"));
        root.addView(baseUrlField);
        root.addView(label("Model"));
        root.addView(modelField);
        root.addView(modelHint);
        root.addView(contextInfo);
        root.addView(label("API key"));
        root.addView(apiKeyField);

        final android.content.SharedPreferences agentPrefs =
            activity.getSharedPreferences(AgentConfig.PREFS, android.content.Context.MODE_PRIVATE);
        confirmCommandsField = new android.widget.CheckBox(activity);
        confirmCommandsField.setText("Ask before running commands");
        confirmCommandsField.setTextSize(12);
        confirmCommandsField.setTextColor(
            ContextCompat.getColor(activity, R.color.text_primary));
        confirmCommandsField.setChecked(
            agentPrefs.getBoolean("agentConfirmCommands", true));
        root.addView(confirmCommandsField);

        reviewEditsField = new android.widget.CheckBox(activity);
        reviewEditsField.setText("Review file edits before applying");
        reviewEditsField.setTextSize(12);
        reviewEditsField.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        reviewEditsField.setChecked(agentPrefs.getBoolean("agentReviewEdits", false));
        root.addView(reviewEditsField);

        TextView hint = new TextView(activity);
        hint.setText("Keys stay on this device in the app's private storage. "
            + "Any OpenAI-compatible endpoint works (OpenAI, Groq, OpenRouter, a custom "
            + "server); Claude uses the Anthropic protocol. The context window is detected "
            + "from the provider, not typed by hand.");
        hint.setTextSize(10);
        hint.setTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        hint.setPadding(0, dp(10), 0, 0);
        root.addView(hint);

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(root);

        dialog = new AlertDialog.Builder(activity)
            .setTitle("Agent settings")
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create();
        dialog.setOnDismissListener(d -> io.shutdownNow());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> save());

        providerSpinner.setOnItemSelectedListener(
            new android.widget.AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(android.widget.AdapterView<?> parent,
                                                     android.view.View view,
                                                     int position, long id) {
                    AgentProvider selected = AgentProvider.values()[position];
                    // The spinner fires once as it is populated; do not
                    // overwrite the saved model/URL on that first callback.
                    if (selected == lastProvider) return;
                    lastProvider = selected;
                    baseUrlField.setText(selected.defaultBaseUrl);
                    modelField.setText(selected.defaultModel);
                    catalog = AgentModelCatalog.loadCache(activity, selected,
                        selected.defaultBaseUrl);
                    updateModelHint();
                    updateContextInfo();
                    if (!apiKeyField.getText().toString().trim().isEmpty()) {
                        fetchModels(false);
                    }
                }

                @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {
                }
            });
        lastProvider = config.provider;

        modelField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override public void afterTextChanged(Editable s) {
                updateContextInfo();
            }
        });

        catalog = AgentModelCatalog.loadCache(activity, config.provider, config.baseUrl);
        updateModelHint();
        updateContextInfo();
        if (!config.apiKey.trim().isEmpty()) fetchModels(false);
    }

    /* --------------------------------------------------------------------- */
    /* Model catalog                                                         */
    /* --------------------------------------------------------------------- */

    private void fetchModels(boolean openPickerAfter) {
        String url = baseUrlField.getText().toString().trim();
        String key = apiKeyField.getText().toString().trim();
        AgentProvider provider = currentProvider();
        if (url.isEmpty()) {
            toast("Set the base URL first");
            return;
        }
        if (!openPickerAfter) modelHint.setText("Fetching models…");
        io.execute(() -> {
            try {
                List<AgentModelCatalog.ModelInfo> models =
                    AgentModelCatalog.fetch(provider, url, key);
                AgentModelCatalog.saveCache(activity, provider, url, models);
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || dialog == null || !dialog.isShowing()) {
                        return;
                    }
                    catalog = models;
                    updateModelHint();
                    updateContextInfo();
                    if (openPickerAfter) showModelPicker();
                });
            } catch (Exception e) {
                String message = e.getMessage();
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || dialog == null || !dialog.isShowing()) {
                        return;
                    }
                    updateModelHint();
                    if (openPickerAfter) {
                        if (!catalog.isEmpty()) {
                            showModelPicker();
                        } else {
                            new AlertDialog.Builder(activity)
                                .setTitle("Could not fetch models")
                                .setMessage(message == null ? "Unknown error" : message)
                                .setPositiveButton("OK", null)
                                .show();
                        }
                    }
                });
            }
        });
    }

    private void updateModelHint() {
        if (catalog.isEmpty()) {
            modelHint.setText("Fetch models from the provider");
        } else {
            modelHint.setText(catalog.size() + " models available · tap to choose");
        }
    }

    private void updateContextInfo() {
        int context = AgentModelCatalog.resolveContextWindow(
            modelField.getText().toString().trim(), currentProvider(), catalog);
        contextInfo.setText("Context window: " + TokenEstimator.format(context)
            + " · detected automatically");
    }

    private AgentProvider currentProvider() {
        int pos = providerSpinner.getSelectedItemPosition();
        return AgentProvider.values()[Math.max(0,
            Math.min(AgentProvider.values().length - 1, pos))];
    }

    private void showModelPicker() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, dp(8), pad, 0);
        root.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(420)));

        EditText filter = new EditText(activity);
        filter.setHint("Filter models");
        filter.setSingleLine(true);
        filter.setTextSize(13);
        filter.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        filter.setHintTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        filter.setBackground(ContextCompat.getDrawable(activity, R.drawable.edittext_ide));
        filter.setPadding(dp(10), dp(6), dp(10), dp(6));
        root.addView(filter, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final List<AgentModelCatalog.ModelInfo> filtered =
            new ArrayList<>(catalog);
        final List<String> labels = new ArrayList<>();
        for (AgentModelCatalog.ModelInfo m : filtered) labels.add(m.toString());

        ListView list = new ListView(activity);
        ArrayAdapter<String> listAdapter = new ArrayAdapter<>(activity,
            android.R.layout.simple_list_item_1, labels);
        list.setAdapter(listAdapter);
        list.setDivider(null);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listLp.topMargin = dp(8);
        root.addView(list, listLp);

        AlertDialog picker = new AlertDialog.Builder(activity)
            .setTitle("Choose a model")
            .setView(root)
            .setNegativeButton("Cancel", null)
            .create();

        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase();
                filtered.clear();
                labels.clear();
                for (AgentModelCatalog.ModelInfo m : catalog) {
                    boolean match = q.isEmpty()
                        || m.id.toLowerCase().contains(q)
                        || (m.name != null && m.name.toLowerCase().contains(q));
                    if (match) {
                        filtered.add(m);
                        labels.add(m.toString());
                    }
                }
                listAdapter.notifyDataSetChanged();
            }
        });

        list.setOnItemClickListener((parent, view, position, id) -> {
            AgentModelCatalog.ModelInfo chosen = filtered.get(position);
            modelField.setText(chosen.id);
            updateContextInfo();
            picker.dismiss();
        });
        picker.show();
    }

    /* --------------------------------------------------------------------- */
    /* Save                                                                  */
    /* --------------------------------------------------------------------- */

    private void save() {
        config.provider = currentProvider();
        config.baseUrl = baseUrlField.getText().toString().trim();
        config.model = modelField.getText().toString().trim();
        config.apiKey = apiKeyField.getText().toString().trim();
        config.resolveContextWindow(activity);
        config.save(activity);
        if (confirmCommandsField != null || reviewEditsField != null) {
            android.content.SharedPreferences.Editor prefs = activity
                .getSharedPreferences(AgentConfig.PREFS, android.content.Context.MODE_PRIVATE).edit();
            if (confirmCommandsField != null) {
                prefs.putBoolean("agentConfirmCommands",
                    confirmCommandsField.isChecked());
            }
            if (reviewEditsField != null) {
                prefs.putBoolean("agentReviewEdits", reviewEditsField.isChecked());
            }
            prefs.apply();
        }
        AgentModelCatalog.saveCache(activity, config.provider, config.baseUrl, catalog);
        dialog.dismiss();
        if (onSaved != null) onSaved.run();
    }

    /* --------------------------------------------------------------------- */
    /* Helpers                                                               */
    /* --------------------------------------------------------------------- */

    private static String[] providerNames() {
        AgentProvider[] values = AgentProvider.values();
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) names[i] = values[i].title;
        return names;
    }

    private static int indexOf(AgentProvider provider) {
        AgentProvider[] values = AgentProvider.values();
        for (int i = 0; i < values.length; i++) {
            if (values[i] == provider) return i;
        }
        return 0;
    }

    private EditText field(String hint, String value, int inputType) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setTextSize(13);
        e.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        e.setHintTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        e.setBackground(ContextCompat.getDrawable(activity, R.drawable.edittext_ide));
        e.setPadding(dp(10), dp(8), dp(10), dp(8));
        e.setSingleLine(true);
        e.setInputType(inputType);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        e.setLayoutParams(lp);
        return e;
    }

    private TextView label(String text) {
        TextView t = new TextView(activity);
        t.setText(text);
        t.setTextSize(11);
        t.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        t.setPadding(0, dp(8), 0, dp(3));
        return t;
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
