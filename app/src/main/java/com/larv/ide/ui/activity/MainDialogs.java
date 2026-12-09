package com.larv.ide.ui.activity;

import com.larv.ide.R;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.larv.ide.ui.dialog.SettingsDialog;

/**
 * Owns the IDE's dialogs: Help, About, Settings, Linux-runtime setup and the
 * shared input/scroll helpers they use. Extracted from MainActivity so the
 * activity only coordinates state.
 */
final class MainDialogs {

    private MainDialogs() {
    }

    static void showHelp(Activity activity) {
        android.widget.ScrollView scroller = new android.widget.ScrollView(activity);
        android.widget.LinearLayout root = new android.widget.LinearLayout(activity);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        root.setPadding(pad, dp(activity, 12), pad, dp(activity, 8));
        scroller.addView(root);

        android.widget.TextView t = new android.widget.TextView(activity);
        t.setText("Larv Code Help\n\n"
            + "1. Create a project from Build - (project creator) or the welcome screen.\n"
            + "2. Open a file and edit it in Monaco.\n"
            + "3. Run only works for runnable files with a real entry point:\n"
            + "   Java needs static void main(String[]), C/C++ needs int main().\n"
            + "4. Python/JavaScript scripts run directly; HTML/CSS open the preview.\n"
            + "5. Install languages, databases and build tools from Packages (nothing is bundled).\n"
            + "6. Open a real Linux terminal from Build - Open Terminal.\n"
            + "7. Use Search - Search in Project to find text across files.\n"
            + "8. Sessions (tabs, cursors, unsaved buffers) are restored automatically.\n");
        t.setTextSize(13);
        t.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        root.addView(t);

        new AlertDialog.Builder(activity)
            .setTitle("Help")
            .setView(scroller)
            .setPositiveButton("Close", null)
            .show();
    }

    static void showSettings(Activity activity, SharedPreferences prefs, int accentColor,
                             Runnable applyEditorPrefs, Runnable onAccentChanged,
                             Runnable onInspectionSettingsChanged,
                             Runnable onLanguageServerSettingsChanged) {
        showSettings(activity, prefs, accentColor, applyEditorPrefs, onAccentChanged,
            onInspectionSettingsChanged, onLanguageServerSettingsChanged, null);
    }

    /** Open Settings directly on one page (for example {@code "lsp"}). */
    static void showSettings(Activity activity, SharedPreferences prefs, int accentColor,
                             Runnable applyEditorPrefs, Runnable onAccentChanged,
                             Runnable onInspectionSettingsChanged,
                             Runnable onLanguageServerSettingsChanged,
                             String initialPage) {
        SettingsDialog.show(activity, new SettingsDialog.Callbacks() {
            @Override public SharedPreferences prefs() { return prefs; }
            @Override public int accentColor() { return accentColor; }
            @Override public void onAccentChanged(String newAccent) { onAccentChanged.run(); }
            @Override public void onEditorSettingsApplied(String themeId, String fontFamily,
                                                          int fontSize, int tabSize) {
                // Prefs are already saved by the dialog; apply live now + once
                // more after a beat (covers a WebView that is still loading).
                // onEditorReady re-applies on next open regardless.
                applyEditorPrefs.run();
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                    applyEditorPrefs, 600);
                Toast.makeText(activity,
                    "Editor: " + fontSize + " pt applied", Toast.LENGTH_SHORT).show();
            }
            @Override public void onInspectionSettingsApplied() {
                onInspectionSettingsChanged.run();
            }
            @Override public void onLanguageServerSettingsApplied() {
                onLanguageServerSettingsChanged.run();
            }
        }, initialPage);
    }

    /** In-app Linux runtime setup: download bootstrap (arm64, WiFi) - no external app. */
    static void showEmbeddedSetup(Activity activity,
                                  com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend backend,
                                  SharedPreferences prefs, TextView statusText) {
        com.larv.ide.infrastructure.run.backend.ExecutionBackend.SetupState state =
            backend != null ? backend.setupState()
                : com.larv.ide.infrastructure.run.backend.ExecutionBackend.SetupState.EMBEDDED_MISSING;
        if (state == com.larv.ide.infrastructure.run.backend.ExecutionBackend.SetupState.READY) {
            Toast.makeText(activity, "Linux runtime ready", Toast.LENGTH_SHORT).show();
            return;
        }
        if (state == com.larv.ide.infrastructure.run.backend.ExecutionBackend.SetupState.EMBEDDED_INSTALLING) {
            Toast.makeText(activity, "Linux runtime is downloading-", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(activity)
            .setTitle("Linux runtime required")
            .setMessage("C/C++ and real-world toolchains (clang, javac, python, node) run "
                + "inside Larv Code - no external app needed.\n\n"
                + "Download the Linux bootstrap (~100-150 MB, arm64, WiFi recommended) "
                + "to unlock C/C++ templates and Run?")
            .setPositiveButton("Download", (d, w) -> {
                Toast.makeText(activity, "Downloading Linux runtime-", Toast.LENGTH_LONG).show();
                statusText.setText("Downloading Linux runtime-");
                backend.installer().installAsync(
                    prefs.getString("embeddedBootstrapUrl", null),
                    new com.larv.ide.infrastructure.run.backend.embedded.PrefixInstaller.Listener() {
                        @Override public void onProgress(String stage, int percent) {
                            activity.runOnUiThread(() -> statusText.setText(stage));
                        }
                        @Override public void onComplete() {
                            activity.runOnUiThread(() -> {
                                com.larv.ide.infrastructure.project.ProjectManager.setCppEnabled(true);
                                statusText.setText("Linux runtime ready");
                                Toast.makeText(activity,
                                    "Linux runtime ready - C/C++ unlocked",
                                    Toast.LENGTH_LONG).show();
                            });
                        }
                        @Override public void onError(String message) {
                            activity.runOnUiThread(() -> {
                                statusText.setText("Linux runtime failed");
                                Toast.makeText(activity,
                                    "Download failed: " + message, Toast.LENGTH_LONG).show();
                            });
                        }
                    });
            })
            .setNegativeButton("Later", null)
            .show();
    }

    static void showAbout(Activity activity, int accentColor) {
        String version = "1.1";
        try {
            version = activity.getPackageManager()
                .getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }

        android.widget.ScrollView scroller = new android.widget.ScrollView(activity);
        android.widget.LinearLayout root = new android.widget.LinearLayout(activity);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        root.setPadding(pad, dp(activity, 16), pad, dp(activity, 12));
        scroller.addView(root);

        // ---- Header: icon tile, name, version, tagline ---------------------
        android.widget.LinearLayout header = new android.widget.LinearLayout(activity);
        header.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);

        android.widget.ImageView icon = new android.widget.ImageView(activity);
        icon.setImageResource(R.drawable.ic_larvey);
        icon.setPadding(dp(activity, 9), dp(activity, 9), dp(activity, 9), dp(activity, 9));
        icon.setBackgroundResource(R.drawable.bg_welcome_icon);
        header.addView(icon, new android.widget.LinearLayout.LayoutParams(
            dp(activity, 52), dp(activity, 52)));

        android.widget.LinearLayout headerText = new android.widget.LinearLayout(activity);
        headerText.setOrientation(android.widget.LinearLayout.VERTICAL);
        headerText.setPadding(dp(activity, 14), 0, 0, 0);

        android.widget.TextView title = new android.widget.TextView(activity);
        title.setText("Larv Code");
        title.setTextSize(22);
        title.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        headerText.addView(title);

        android.widget.TextView subtitle = new android.widget.TextView(activity);
        subtitle.setText("Version " + version + "  ·  com.larv.ide");
        subtitle.setTextSize(11);
        subtitle.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        subtitle.setPadding(0, dp(activity, 2), 0, 0);
        headerText.addView(subtitle);

        android.widget.TextView tagline = new android.widget.TextView(activity);
        tagline.setText("A real-world code IDE for Android");
        tagline.setTextSize(12);
        tagline.setTextColor(accentColor);
        tagline.setPadding(0, dp(activity, 3), 0, 0);
        headerText.addView(tagline);

        header.addView(headerText, new android.widget.LinearLayout.LayoutParams(
            0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header);

        // ---- Capability chips ----------------------------------------------
        android.widget.HorizontalScrollView chipScroll =
            new android.widget.HorizontalScrollView(activity);
        chipScroll.setHorizontalScrollBarEnabled(false);
        android.widget.LinearLayout chips = new android.widget.LinearLayout(activity);
        chips.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(activity, 12), 0, dp(activity, 2));
        for (String chip : new String[]{"Offline-first", "No account", "Monaco editor",
                "Real terminal", "On-demand packages"}) {
            chips.addView(createAboutChip(activity, chip));
        }
        chipScroll.addView(chips);
        root.addView(chipScroll);

        root.addView(createAboutDivider(activity));
        root.addView(createAboutSectionTitle(activity, "Why Larv Code exists"));
        root.addView(createAboutBody(activity,
            "Larv Code exists because a phone should not stand between a student and a degree. "
            + "In Gaza, many students cannot afford a laptop, yet they are expected to write Java, "
            + "data-structure and database assignments. This IDE puts a real editor, compilers, "
            + "interpreters, databases and a Linux terminal on the one device they already own — "
            + "offline-first, no account, no subscription."));
        root.addView(createAboutBody(activity,
            "It is for students, self-taught developers and anyone who wants to write and run real "
            + "code on Android without a PC. Nothing is bundled: languages and tools are installed "
            + "on demand from Packages, so the app stays small and works on 2 GB devices."));

        root.addView(createAboutSectionTitle(activity, "Developer"));
        android.widget.LinearLayout devCard = createAboutCard(activity);
        android.widget.TextView devName = new android.widget.TextView(activity);
        devName.setText("Abd Allah Al Habbash (Habbash)");
        devName.setTextSize(14);
        devName.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        devName.setTypeface(null, android.graphics.Typeface.BOLD);
        devCard.addView(devName);
        android.widget.TextView devRole = new android.widget.TextView(activity);
        devRole.setText("Software engineer from Gaza · University of Palestine\n"
            + "Designed, built and maintained independently.");
        devRole.setTextSize(12);
        devRole.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        devRole.setPadding(0, dp(activity, 3), 0, dp(activity, 6));
        devCard.addView(devRole);
        devCard.addView(createAboutLinkRow(activity, accentColor,
            "Email", "habbashx1@gmail.com", "mailto:habbashx1@gmail.com"));
        devCard.addView(createAboutLinkRow(activity, accentColor,
            "WhatsApp", "+972 56 716 2449", "tel:+972567162449"));
        devCard.addView(createAboutLinkRow(activity, accentColor,
            "GitHub", "github.com/HabbashX", "https://github.com/HabbashX"));
        root.addView(devCard);

        root.addView(createAboutDivider(activity));
        root.addView(createAboutSectionTitle(activity, "Support Larv Code"));
        root.addView(createAboutBody(activity,
            "Larv Code is free and stays free for students. If it helps you, a donation keeps "
            + "development, testing on real devices and new language support going. Every "
            + "contribution — even small — helps another student code on the phone they already have. "
            + "Thank you."));

        android.widget.LinearLayout donateCard = new android.widget.LinearLayout(activity);
        donateCard.setOrientation(android.widget.LinearLayout.VERTICAL);
        donateCard.setBackground(ContextCompat.getDrawable(activity, R.drawable.edittext_ide));
        donateCard.setPadding(dp(activity, 14), dp(activity, 12),
            dp(activity, 14), dp(activity, 12));
        android.widget.LinearLayout.LayoutParams cardLp =
            new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(activity, 8);
        donateCard.setLayoutParams(cardLp);

        android.widget.TextView donateLabel = new android.widget.TextView(activity);
        donateLabel.setText("PayPal wallet");
        donateLabel.setTextSize(11);
        donateLabel.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        donateCard.addView(donateLabel);

        android.widget.TextView walletNumber = new android.widget.TextView(activity);
        walletNumber.setText("0567162449");
        walletNumber.setTextSize(18);
        walletNumber.setTextColor(accentColor);
        walletNumber.setTypeface(null, android.graphics.Typeface.BOLD);
        walletNumber.setTextIsSelectable(true);
        walletNumber.setOnClickListener(v -> copyWallet(activity));
        donateCard.addView(walletNumber);

        android.widget.TextView walletOwner = new android.widget.TextView(activity);
        walletOwner.setText("Wallet owner: Abd Allah Al Habbash\nTap the number to copy it.");
        walletOwner.setTextSize(12);
        walletOwner.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        walletOwner.setPadding(0, dp(activity, 2), 0, 0);
        donateCard.addView(walletOwner);

        root.addView(donateCard);

        android.widget.TextView licenceNote = new android.widget.TextView(activity);
        licenceNote.setText(
            "Licence: LarvIDE Educational Source-Available v1.0  ·  Free for study & private "
            + "modification. Publishing a modified version requires permission. See PERMISSIONS.md");
        licenceNote.setTextSize(10);
        licenceNote.setTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        licenceNote.setPadding(0, dp(activity, 16), 0, 0);
        root.addView(licenceNote);

        new AlertDialog.Builder(activity)
            .setView(scroller)
            .setPositiveButton("Close", null)
            .setNeutralButton("GitHub", (d, w) -> {
                try {
                    activity.startActivity(new android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/HabbashX")));
                } catch (Exception ignored) {
                }
            })
            .setNegativeButton("Copy PayPal wallet", (d, w) -> copyWallet(activity))
            .show();
    }

    private static void copyWallet(Activity activity) {
        android.content.ClipboardManager cm =
            (android.content.ClipboardManager) activity.getSystemService(
                android.content.Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText(
                "PayPal wallet", "0567162449"));
            Toast.makeText(activity, "PayPal wallet copied: 0567162449",
                Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Database settings for the current project: choose SQLite or PostgreSQL,
     * save the connection, and optionally open a real sqlite3/psql console.
     */
    static void showDatabase(MainActivity activity) {
        if (activity.currentProject == null) {
            Toast.makeText(activity, "Open a project first", Toast.LENGTH_SHORT).show();
            return;
        }
        final java.io.File projectRoot = activity.currentProject.getRootDir();
        com.larv.ide.infrastructure.database.DatabaseConnection current =
            com.larv.ide.infrastructure.database.DatabaseStore.load(activity.prefs, projectRoot);

        android.widget.LinearLayout root = new android.widget.LinearLayout(activity);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        int p = dp(activity, 20);
        root.setPadding(p, dp(activity, 8), p, dp(activity, 4));

        TextView hint = new TextView(activity);
        hint.setText("Run .sql files against a local SQLite file or a PostgreSQL server. "
            + "Clients are installed from Packages → Databases.");
        hint.setTextSize(12);
        hint.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        hint.setPadding(0, 0, 0, dp(activity, 8));
        root.addView(hint);

        android.widget.RadioGroup engineGroup = new android.widget.RadioGroup(activity);
        engineGroup.setOrientation(android.widget.RadioGroup.HORIZONTAL);
        android.widget.RadioButton sqliteRadio = new android.widget.RadioButton(activity);
        sqliteRadio.setText("SQLite");
        sqliteRadio.setId(101);
        android.widget.RadioButton postgresRadio = new android.widget.RadioButton(activity);
        postgresRadio.setText("PostgreSQL");
        postgresRadio.setId(102);
        engineGroup.addView(sqliteRadio);
        engineGroup.addView(postgresRadio);
        boolean postgres = current.engine
            == com.larv.ide.infrastructure.database.DatabaseConnection.Engine.POSTGRESQL;
        (postgres ? postgresRadio : sqliteRadio).setChecked(true);
        root.addView(engineGroup);

        android.widget.LinearLayout sqliteBox = new android.widget.LinearLayout(activity);
        sqliteBox.setOrientation(android.widget.LinearLayout.VERTICAL);
        EditText sqlitePath = createIdeInput(activity, "database.db");
        sqlitePath.setText(current.sqlitePath);
        sqliteBox.addView(label(activity, "SQLite database file (relative to project)"));
        sqliteBox.addView(sqlitePath);
        root.addView(sqliteBox);

        android.widget.LinearLayout pgBox = new android.widget.LinearLayout(activity);
        pgBox.setOrientation(android.widget.LinearLayout.VERTICAL);
        EditText host = createIdeInput(activity, "127.0.0.1");
        host.setText(current.host.isEmpty() ? "127.0.0.1" : current.host);
        EditText port = createIdeInput(activity, "5432");
        port.setText(current.port.isEmpty() ? "5432" : current.port);
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        EditText user = createIdeInput(activity, "postgres");
        user.setText(current.user);
        EditText database = createIdeInput(activity, "database");
        database.setText(current.database);
        EditText password = createIdeInput(activity, "password (stored locally)");
        password.setText(current.password);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pgBox.addView(label(activity, "Host"));
        pgBox.addView(host);
        pgBox.addView(label(activity, "Port"));
        pgBox.addView(port);
        pgBox.addView(label(activity, "User"));
        pgBox.addView(user);
        pgBox.addView(label(activity, "Database"));
        pgBox.addView(database);
        pgBox.addView(label(activity, "Password"));
        pgBox.addView(password);
        root.addView(pgBox);

        sqliteBox.setVisibility(postgres ? View.GONE : View.VISIBLE);
        pgBox.setVisibility(postgres ? View.VISIBLE : View.GONE);
        engineGroup.setOnCheckedChangeListener((group, id) -> {
            boolean pg = id == postgresRadio.getId();
            sqliteBox.setVisibility(pg ? View.GONE : View.VISIBLE);
            pgBox.setVisibility(pg ? View.VISIBLE : View.GONE);
        });

        final java.util.function.Supplier<com.larv.ide.infrastructure.database.DatabaseConnection> read =
            () -> postgresRadio.isChecked()
                ? com.larv.ide.infrastructure.database.DatabaseConnection.postgres(
                    host.getText().toString(), port.getText().toString(),
                    user.getText().toString(), database.getText().toString(),
                    password.getText().toString())
                : com.larv.ide.infrastructure.database.DatabaseConnection.sqlite(
                    sqlitePath.getText().toString());

        com.google.android.material.button.MaterialButton explore =
            new com.google.android.material.button.MaterialButton(activity, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        explore.setText("Explore tables & diagram…");
        explore.setTextSize(12);
        explore.setAllCaps(false);
        explore.setOnClickListener(v -> {
            com.larv.ide.infrastructure.database.DatabaseConnection connection = read.get();
            String problem = connection.validate();
            if (problem != null) {
                Toast.makeText(activity, problem, Toast.LENGTH_SHORT).show();
                return;
            }
            com.larv.ide.infrastructure.database.DatabaseStore.save(
                activity.prefs, projectRoot, connection);
            DatabaseExplorerDialog.show(activity, connection, projectRoot);
        });
        root.addView(explore);

        android.widget.ScrollView scroller = new android.widget.ScrollView(activity);
        scroller.addView(root);
        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle("Database")
            .setView(scroller)
            .setPositiveButton("Save", null)
            .setNeutralButton("Open console", null)
            .setNegativeButton("Cancel", null)
            .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            com.larv.ide.infrastructure.database.DatabaseConnection connection = read.get();
            String problem = connection.validate();
            if (problem != null) {
                Toast.makeText(activity, problem, Toast.LENGTH_SHORT).show();
                return;
            }
            com.larv.ide.infrastructure.database.DatabaseStore.save(
                activity.prefs, projectRoot, connection);
            Toast.makeText(activity, "Saved · " + connection.describe(),
                Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            com.larv.ide.infrastructure.database.DatabaseConnection connection = read.get();
            String problem = connection.validate();
            if (problem != null) {
                Toast.makeText(activity, problem, Toast.LENGTH_SHORT).show();
                return;
            }
            com.larv.ide.infrastructure.database.DatabaseStore.save(
                activity.prefs, projectRoot, connection);
            activity.runController.openDatabaseConsole(connection, projectRoot);
            dialog.dismiss();
        });
    }

    private static TextView label(Activity activity, String text) {
        TextView label = new TextView(activity);
        label.setText(text);
        label.setTextSize(11);
        label.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        label.setPadding(0, dp(activity, 8), 0, dp(activity, 2));
        return label;
    }

    @androidx.annotation.NonNull
    static EditText createIdeInput(Activity activity, String hint) {
        EditText input = new EditText(activity);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        if (hint != null) {
            input.setHint(hint);
        }
        input.setTextSize(14);
        input.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        input.setHintTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
        input.setBackground(ContextCompat.getDrawable(activity, R.drawable.edittext_ide));
        int p = dp(activity, 12);
        input.setPadding(p, dp(activity, 10), p, dp(activity, 10));
        return input;
    }

    @androidx.annotation.NonNull
    static View wrapDialogView(Activity activity, View view) {
        android.widget.LinearLayout box = new android.widget.LinearLayout(activity);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(dp(activity, 24), dp(activity, 4), dp(activity, 24), dp(activity, 8));
        box.addView(view, new android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    static void deleteRecursive(java.io.File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            java.io.File[] children = file.listFiles();
            if (children != null) {
                for (java.io.File child : children) deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static android.widget.TextView createAboutSectionTitle(Activity activity, String text) {
        android.widget.TextView tv = new android.widget.TextView(activity);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
        tv.setPadding(0, dp(activity, 18), 0, dp(activity, 6));
        return tv;
    }

    private static android.widget.TextView createAboutBody(Activity activity, String text) {
        android.widget.TextView tv = new android.widget.TextView(activity);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        tv.setLineSpacing(dp(activity, 3), 1.0f);
        return tv;
    }

    private static View createAboutDivider(Activity activity) {
        View v = new View(activity);
        v.setBackgroundColor(ContextCompat.getColor(activity, R.color.divider));
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 1));
        lp.topMargin = dp(activity, 12);
        lp.bottomMargin = dp(activity, 4);
        v.setLayoutParams(lp);
        return v;
    }

    /** Small rounded capability tag, matching the welcome screen chips. */
    private static android.widget.TextView createAboutChip(Activity activity, String text) {
        android.widget.TextView chip = new android.widget.TextView(activity);
        chip.setText(text);
        chip.setTextSize(10);
        chip.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        chip.setBackgroundResource(R.drawable.bg_welcome_chip);
        chip.setPadding(dp(activity, 10), dp(activity, 4),
            dp(activity, 10), dp(activity, 4));
        android.widget.LinearLayout.LayoutParams lp =
            new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(activity, 6);
        chip.setLayoutParams(lp);
        return chip;
    }

    /** Rounded surface card used for the developer and support blocks. */
    private static android.widget.LinearLayout createAboutCard(Activity activity) {
        android.widget.LinearLayout card = new android.widget.LinearLayout(activity);
        card.setOrientation(android.widget.LinearLayout.VERTICAL);
        card.setBackground(ContextCompat.getDrawable(activity, R.drawable.edittext_ide));
        card.setPadding(dp(activity, 14), dp(activity, 12),
            dp(activity, 14), dp(activity, 10));
        android.widget.LinearLayout.LayoutParams lp =
            new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, 4);
        card.setLayoutParams(lp);
        return card;
    }

    private static android.widget.LinearLayout createAboutLinkRow(Activity activity,
                                                                  int accentColor,
                                                                  String label, String value,
                                                                  String url) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(activity);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(activity, 6), 0, dp(activity, 2));

        android.widget.TextView name = new android.widget.TextView(activity);
        name.setText(label);
        name.setTextSize(11);
        name.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        name.setMinWidth(dp(activity, 72));
        row.addView(name);

        android.widget.TextView tv = new android.widget.TextView(activity);
        tv.setText(value);
        tv.setTextSize(12);
        tv.setTextColor(accentColor);
        tv.setMaxLines(1);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
            0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);

        android.widget.TextView action = new android.widget.TextView(activity);
        action.setText("->");
        action.setTextSize(12);
        action.setTextColor(accentColor);
        action.setPadding(dp(activity, 8), 0, 0, 0);
        row.addView(action);
        row.setOnClickListener(v -> {
            try {
                activity.startActivity(new android.content.Intent(
                    android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
            } catch (Exception ignored) {
            }
        });
        row.setBackgroundResource(android.R.drawable.list_selector_background);
        return row;
    }
}
