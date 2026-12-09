package com.larv.ide.ui.dialog;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.larv.ide.R;
import com.larv.ide.infrastructure.analysis.LanguageServerManager;

import java.util.List;

/**
 * Live view of the language servers: state, command, restart and stop.
 *
 * <p>Reads a snapshot from {@link LanguageServerManager} once per second while
 * open and never changes a server's lifecycle without an explicit tap.</p>
 */
public final class LspStatusDialog {

    private LspStatusDialog() {
    }

    public static void show(Activity activity, LanguageServerManager manager,
                            String policyLine) {
        if (activity == null || manager == null) return;

        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 16);
        list.setPadding(pad, dp(activity, 8), pad, dp(activity, 8));

        TextView policy = new TextView(activity);
        policy.setText(policyLine == null ? "" : policyLine);
        policy.setTextSize(11);
        policy.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
        policy.setPadding(0, 0, 0, dp(activity, 8));
        list.addView(policy);

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);

        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle("Language servers")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .setNeutralButton("Stop all", null)
            .create();

        Handler handler = new Handler(Looper.getMainLooper());
        final Runnable[] render = new Runnable[1];
        final Runnable[] poll = new Runnable[1];

        render[0] = () -> {
            while (list.getChildCount() > 1) list.removeViewAt(1);
            List<LanguageServerManager.Status> statuses = manager.statuses();
            if (statuses.isEmpty()) {
                TextView none = new TextView(activity);
                none.setText("No language server is enabled.\n\nEnable one in Settings → "
                    + "Language Servers or pin it in the project configuration.");
                none.setTextSize(12);
                none.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));
                list.addView(none);
                return;
            }
            for (LanguageServerManager.Status status : statuses) {
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(activity, 6), 0, dp(activity, 6));

                LinearLayout texts = new LinearLayout(activity);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView title = new TextView(activity);
                title.setText(status.title + " · " + status.stateLabel());
                title.setTextSize(13);
                boolean ok = status.ready;
                title.setTextColor(ContextCompat.getColor(activity,
                    ok ? R.color.success : status.running ? R.color.warning : R.color.text_primary));
                texts.addView(title);

                TextView command = new TextView(activity);
                command.setText(status.command);
                command.setTextSize(9);
                command.setTypeface(android.graphics.Typeface.MONOSPACE);
                command.setTextColor(ContextCompat.getColor(activity, R.color.text_disabled));
                command.setMaxLines(1);
                command.setEllipsize(android.text.TextUtils.TruncateAt.END);
                texts.addView(command);
                row.addView(texts);

                if (!status.running && "java".equals(status.lang)) {
                    TextView install = action(activity, "Install jdtls");
                    install.setOnClickListener(v -> {
                        com.larv.ide.infrastructure.packages.PackageCatalog.Entry entry =
                            com.larv.ide.infrastructure.packages.PackageCatalog.byId("java-lsp");
                        if (entry == null) return;
                        com.larv.ide.infrastructure.install.DownloadService
                            .maybeOfferBackgroundExemption(activity);
                        com.larv.ide.infrastructure.install.PackageInstallManager.get(activity)
                            .enqueue(entry.title, entry.packages, entry.command,
                                entry.flagKey, entry.verifyBinary);
                        android.widget.Toast.makeText(activity,
                            "Installing Java language server in background…",
                            android.widget.Toast.LENGTH_SHORT).show();
                    });
                    row.addView(install);
                }

                TextView restart = action(activity, status.running ? "Restart" : "Start");
                restart.setOnClickListener(v -> {
                    manager.restart(status.lang);
                    render[0].run();
                });
                row.addView(restart);

                if (status.running) {
                    TextView stop = action(activity, "Stop");
                    stop.setOnClickListener(v -> {
                        manager.stop(status.lang);
                        render[0].run();
                    });
                    row.addView(stop);
                }

                list.addView(row);
            }
        };

        poll[0] = () -> {
            if (!dialog.isShowing()) return;
            render[0].run();
            handler.postDelayed(poll[0], 1000);
        };

        dialog.setOnDismissListener(d -> handler.removeCallbacks(poll[0]));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            manager.stopAll();
            render[0].run();
        });
        poll[0].run();
    }

    private static TextView action(Activity activity, String text) {
        TextView button = new TextView(activity);
        button.setText(text);
        button.setTextSize(10);
        button.setTextColor(ContextCompat.getColor(activity, R.color.agent_accent));
        button.setPadding(dp(activity, 8), dp(activity, 6), dp(activity, 8), dp(activity, 6));
        return button;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
