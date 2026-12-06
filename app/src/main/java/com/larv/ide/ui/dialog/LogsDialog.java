package com.larv.ide.ui.dialog;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.larv.ide.infrastructure.logging.AppLog;

import java.io.File;

/**
 * Read-only viewer for the persistent background log ({@code files/logs/larv.log}).
 *
 * <p>Shows the newest lines and lets the user copy, share the file with a
 * developer, or clear it. Reading happens off the main thread because the log
 * can be up to a megabyte.
 */
public final class LogsDialog {

    private static final int TAIL_LINES = 800;

    private LogsDialog() {
    }

    public static void show(Activity activity) {
        File file = AppLog.file();
        if (file == null) {
            Toast.makeText(activity, "Log is not available", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            final String text = AppLog.tail(TAIL_LINES);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                build(activity, text).show();
            });
        }, "logs-read").start();
    }

    private static AlertDialog build(Activity activity, String text) {
        android.widget.TextView view = new android.widget.TextView(activity);
        view.setText(text == null || text.isEmpty() ? "(the log is empty)" : text);
        view.setTextSize(9);
        view.setTextColor(activity.getColor(com.larv.ide.R.color.text_secondary));
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        int pad = Math.round(14 * activity.getResources().getDisplayMetrics().density);
        view.setPadding(pad, pad, pad, pad);

        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(view);

        return new AlertDialog.Builder(activity)
            .setTitle("Logs")
            .setView(scroll)
            .setPositiveButton("Share", (d, w) -> share(activity))
            .setNeutralButton("Copy", (d, w) -> {
                ClipboardManager cm = (ClipboardManager) activity
                    .getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("logs", text));
                Toast.makeText(activity, "Log copied", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Close", null)
            .create();
    }

    private static void share(Activity activity) {
        File file = AppLog.file();
        if (file == null || !file.isFile()) {
            Toast.makeText(activity, "Log file is missing", Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = FileProvider.getUriForFile(activity,
            activity.getPackageName() + ".fileprovider", file);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.putExtra(Intent.EXTRA_SUBJECT, "Larv Code logs");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(Intent.createChooser(intent, "Share logs"));
    }
}
