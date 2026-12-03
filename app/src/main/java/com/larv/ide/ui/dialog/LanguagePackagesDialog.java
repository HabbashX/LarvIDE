package com.larv.ide.ui.dialog;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.larv.ide.R;
import com.larv.ide.infrastructure.analysis.LanguageServerManager;
import com.larv.ide.infrastructure.install.PackageInstallManager;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.TermuxPackageInstaller;
import com.larv.ide.infrastructure.setup.SetupConfig;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One-stop language setup: the runtime/compiler a language needs plus its
 * optional language server. Installing a server never enables it — LSP stays
 * off until the user explicitly opts in from Settings, because servers run as
 * extra processes and can use hundreds of MB on low-end devices.
 *
 * <p>Termux's repository has no {@code jdtls}, {@code pylsp} or
 * {@code typescript-language-server} packages, so the servers are installed the
 * way their projects distribute them: pip for Python and npm for TypeScript.
 * {@code clangd} ships inside the {@code clang} package.
 */
public final class LanguagePackagesDialog {

    private static final String PREFS = "larv_ide";

    private static final class Pack {
        final String title;
        final String[] runtimePackages;
        final String runtimeNote;
        /** Null when no automatic server is available for this language. */
        final String[] lspPackages;
        final String lspCommand;
        final String lspFlag;
        final String lspVerify;
        final String lspNote;

        Pack(String title, String[] runtimePackages, String runtimeNote,
             String[] lspPackages, String lspCommand, String lspFlag,
             String lspVerify, String lspNote) {
            this.title = title;
            this.runtimePackages = runtimePackages;
            this.runtimeNote = runtimeNote;
            this.lspPackages = lspPackages;
            this.lspCommand = lspCommand;
            this.lspFlag = lspFlag;
            this.lspVerify = lspVerify;
            this.lspNote = lspNote;
        }
    }

    private static final Pack[] PACKS = {
        new Pack("Java", new String[]{"openjdk-17"}, "javac + JRE", null, null, null, null,
            "Eclipse JDT (jdtls) is not packaged by Termux. Install it manually "
                + "only if you need Java LSP features."),
        new Pack("Python", new String[]{"python"}, "python3 interpreter",
            new String[]{"python", "python-pip"},
            "python3 -m pip install --no-cache-dir --upgrade python-lsp-server",
            "python-lsp-server", "pylsp", "pylsp · installed with pip"),
        new Pack("C / C++", new String[]{"clang"}, "clang / clang++ (includes clangd)",
            new String[]{"clang"}, null, "clangd", "clangd", "clangd · bundled with clang"),
        new Pack("JavaScript / TypeScript", new String[]{"nodejs", "npm"}, "node + npm",
            new String[]{"nodejs", "npm"},
            "npm install -g typescript-language-server typescript",
            "typescript-language-server", "typescript-language-server",
            "typescript-language-server · installed with npm"),
        new Pack("Go", new String[]{"golang"}, "go toolchain", null, null, null, null, null),
        new Pack("PHP", new String[]{"php"}, "php interpreter", null, null, null, null, null),
        new Pack("Ruby", new String[]{"ruby"}, "ruby interpreter", null, null, null, null, null),
        new Pack("Rust", new String[]{"rust"}, "rustc + cargo", null, null, null, null, null)
    };

    private LanguagePackagesDialog() {}

    public static void show(@NonNull Activity activity,
                            @NonNull EmbeddedLinuxBackend backend) {
        new Sheet(activity, backend).show();
    }

    private static final class Sheet {
        final Activity activity;
        final TermuxPackageInstaller installer;
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        final Set<String> installed = new HashSet<>();
        final Map<String, TextView> states = new HashMap<>();
        final Map<String, MaterialButton> buttons = new HashMap<>();
        BottomSheetDialog dialog;
        TextView status;
        final PackageInstallManager.Listener downloadsListener;

        Sheet(Activity activity, EmbeddedLinuxBackend backend) {
            this.activity = activity;
            this.installer = new TermuxPackageInstaller(activity, backend);
            this.downloadsListener = () -> {
                PackageInstallManager manager = PackageInstallManager.get(activity);
                for (PackageInstallManager.Job job : manager.jobs()) {
                    if (job.isRunning()) continue;
                    if (job.getState() == PackageInstallManager.State.SUCCESS) {
                        installed.addAll(job.getPackages());
                    }
                    status.setText(job.getDetail());
                }
                refreshAll();
            };
        }

        private SharedPreferences prefs() {
            return activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
        }

        void show() {
            LinearLayout root = new LinearLayout(activity);
            root.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(16);
            root.setPadding(pad, dp(10), pad, dp(12));

            TextView title = new TextView(activity);
            title.setText("Language toolchains");
            title.setTextSize(20);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
            root.addView(title);

            TextView note = new TextView(activity);
            note.setText("Install only the runtime you need. Language servers are "
                + "optional, disabled by default, and can use 100–400 MB of RAM each.");
            note.setTextSize(12);
            note.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
            note.setPadding(0, dp(4), 0, dp(8));
            root.addView(note);

            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            for (Pack pack : PACKS) addLanguageCard(content, pack);

            ScrollView scroller = new ScrollView(activity);
            scroller.addView(content);
            scroller.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            root.addView(scroller);

            MaterialButton disableAll = new MaterialButton(activity, null, 0);
            disableAll.setText("Disable all language servers");
            disableAll.setAllCaps(false);
            disableAll.setTextSize(12);
            disableAll.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
            disableAll.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                android.graphics.Color.TRANSPARENT));
            disableAll.setOnClickListener(v -> disableAllServers());
            root.addView(disableAll);

            status = new TextView(activity);
            status.setText("Checking installed packages…");
            status.setTextSize(11);
            status.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
            status.setPadding(0, dp(4), 0, 0);
            root.addView(status);

            dialog = new BottomSheetDialog(activity);
            dialog.setContentView(root);
            dialog.setOnDismissListener(d -> {
                PackageInstallManager.get(activity).removeListener(downloadsListener);
                executor.shutdownNow();
            });
            dialog.setOnShowListener(d -> {
                View sheet = dialog.findViewById(
                    com.google.android.material.R.id.design_bottom_sheet);
                if (sheet != null) {
                    BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                    behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                    behavior.setSkipCollapsed(true);
                    sheet.getLayoutParams().height = (int)
                        (activity.getResources().getDisplayMetrics().heightPixels * 0.86f);
                }
                scroller.post(() -> scroller.scrollTo(0, 0));
            });
            dialog.show();
            PackageInstallManager.get(activity).addListener(downloadsListener);

            executor.execute(() -> {
                Set<String> found = new HashSet<>();
                try {
                    found.addAll(installer.installedPackages());
                } catch (Exception ignored) {
                }
                activity.runOnUiThread(() -> {
                    installed.clear();
                    installed.addAll(found);
                    refreshAll();
                    status.setText(installed.size() + " package(s) installed");
                });
            });
        }

        private void addLanguageCard(LinearLayout parent, Pack pack) {
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(ContextCompat.getColor(activity, R.color.input_background));
            bg.setCornerRadius(dp(8));
            card.setBackground(bg);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            card.setLayoutParams(lp);

            TextView name = new TextView(activity);
            name.setText(pack.title);
            name.setTextSize(15);
            name.setTypeface(null, android.graphics.Typeface.BOLD);
            name.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
            card.addView(name);

            addComponent(card, pack, "runtime", "Runtime / compiler",
                pack.runtimeNote);
            if (pack.lspPackages != null) {
                addComponent(card, pack, "lsp", "Language server (LSP)",
                    pack.lspNote + " · disabled by default");
            } else {
                TextView noLsp = new TextView(activity);
                noLsp.setText(pack.lspNote != null
                    ? pack.lspNote : "No bundled LSP server for this language.");
                noLsp.setTextSize(11);
                noLsp.setTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
                noLsp.setPadding(0, dp(8), 0, 0);
                card.addView(noLsp);
            }
            parent.addView(card);
        }

        private void addComponent(LinearLayout card, Pack pack, String slot, String kind,
                                  String note) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, 0);

            LinearLayout texts = new LinearLayout(activity);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView kindView = new TextView(activity);
            String packageLabel = "runtime".equals(slot)
                ? String.join(", ", pack.runtimePackages)
                : String.join(", ", pack.lspPackages);
            kindView.setText(kind + "  ·  " + packageLabel);
            kindView.setTextSize(12);
            kindView.setTextColor(ContextCompat.getColor(activity, R.color.text_primary));
            texts.addView(kindView);

            TextView noteView = new TextView(activity);
            noteView.setText(note);
            noteView.setTextSize(11);
            noteView.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
            texts.addView(noteView);

            TextView state = new TextView(activity);
            state.setText("Checking…");
            state.setTextSize(11);
            state.setTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
            texts.addView(state);
            row.addView(texts);

            MaterialButton install = new MaterialButton(activity, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
            install.setText("Install");
            install.setTextSize(11);
            install.setAllCaps(false);
            install.setMinimumHeight(dp(34));
            install.setMinHeight(dp(34));
            install.setPadding(dp(10), 0, dp(10), 0);
            install.setOnClickListener(v -> install(pack, slot, install, state));
            row.addView(install);

            String key = key(pack, slot);
            states.put(key, state);
            buttons.put(key, install);
            card.addView(row);
        }

        private static String key(Pack pack, String slot) {
            return pack.title + "|" + slot;
        }

        private boolean isInstalled(Pack pack, String slot) {
            if ("runtime".equals(slot)) {
                return installed.contains(pack.runtimePackages[0]);
            }
            if (pack.lspPackages == null) return false;
            if (pack.lspCommand != null) {
                return prefs().getBoolean(SetupConfig.lspFlag(pack.lspFlag), false);
            }
            return installed.contains(pack.lspPackages[0]);
        }

        private void refreshAll() {
            for (Pack pack : PACKS) {
                refresh(pack, "runtime");
                if (pack.lspPackages != null) refresh(pack, "lsp");
            }
        }

        private void refresh(Pack pack, String slot) {
            String key = key(pack, slot);
            TextView state = states.get(key);
            MaterialButton button = buttons.get(key);
            if (state == null || button == null) return;
            boolean isInstalled = isInstalled(pack, slot);
            state.setText(isInstalled ? "Installed" : "Not installed");
            state.setTextColor(ContextCompat.getColor(activity,
                isInstalled ? R.color.success : R.color.text_disabled));
            button.setText(isInstalled ? "Reinstall" : "Install");
            button.setEnabled(true);
        }

        private void install(Pack pack, String slot, MaterialButton button, TextView state) {
            button.setEnabled(false);
            state.setText("Added to Downloads");
            state.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
            PackageInstallManager manager = PackageInstallManager.get(activity);
            if ("runtime".equals(slot)) {
                manager.enqueue(pack.title + " runtime",
                    Arrays.asList(pack.runtimePackages), null, null, null);
                status.setText("Installing " + pack.title + " runtime in the background"
                    + " — see Downloads");
            } else {
                manager.enqueue(pack.title + " language server",
                    Arrays.asList(pack.lspPackages), pack.lspCommand, pack.lspFlag,
                    pack.lspVerify);
                status.setText("Installing " + pack.title + " language server in the"
                    + " background — see Downloads");
            }
        }

        private void disableAllServers() {
            SharedPreferences.Editor editor = prefs().edit();
            for (String lang : LanguageServerManager.LANGS) {
                editor.putBoolean("lsp." + lang + ".enabled", false);
            }
            editor.apply();
            Toast.makeText(activity,
                "All language servers disabled. Enable one in Settings → Editor → Language Servers.",
                Toast.LENGTH_LONG).show();
        }

        private int dp(int value) {
            return Math.round(value * activity.getResources().getDisplayMetrics().density);
        }
    }
}
