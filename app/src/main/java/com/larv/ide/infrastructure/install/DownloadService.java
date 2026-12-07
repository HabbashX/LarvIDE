package com.larv.ide.infrastructure.install;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.larv.ide.R;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Keeps downloads and installs alive in the background and shows their state:
 * one ongoing notification with progress while work is running, and a normal
 * notification when each item finishes.
 *
 * <p>Used by the Linux bootstrap installer and the package install manager, so
 * every long download in the IDE behaves the same: leave the app, come back,
 * and the work is still there with a notification telling you when it ended.</p>
 */
public class DownloadService extends Service {

    private static final String TAG = "DownloadService";

    public static final String ACTION_PROGRESS = "com.larv.ide.DOWNLOAD_PROGRESS";
    public static final String ACTION_FINISHED = "com.larv.ide.DOWNLOAD_FINISHED";
    public static final String EXTRA_KEY = "key";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_PERCENT = "percent";
    public static final String EXTRA_ERROR = "error";

    private static final int PROGRESS_ID = 0x4C41;
    private static final String CHANNEL_PROGRESS = "larv_downloads";
    private static final String CHANNEL_DONE = "larv_downloads_done";

    /** Active tasks, aggregated into the single ongoing notification. */
    private static final Map<String, Task> ACTIVE = new LinkedHashMap<>();

    private static final class Task {
        String title;
        String text = "";
        int percent = -1;
    }

    /* ------------------------------------------------------------ public API */

    public static void started(Context context, String key, String title) {
        progress(context, key, title, "Starting…", -1);
    }

    public static void progress(Context context, String key, String title, String text,
                                int percent) {
        if (context == null) return;
        Intent intent = new Intent(context, DownloadService.class)
            .setAction(ACTION_PROGRESS)
            .putExtra(EXTRA_KEY, key)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_TEXT, text)
            .putExtra(EXTRA_PERCENT, percent);
        try {
            ContextCompat.startForegroundService(context, intent);
        } catch (Exception e) {
            Log.w(TAG, "Cannot start the download service", e);
        }
    }

    public static void finished(Context context, String key, String title, String text,
                                boolean error) {
        if (context == null) return;
        Intent intent = new Intent(context, DownloadService.class)
            .setAction(ACTION_FINISHED)
            .putExtra(EXTRA_KEY, key)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_TEXT, text == null ? "" : text)
            .putExtra(EXTRA_ERROR, error);
        try {
            ContextCompat.startForegroundService(context, intent);
        } catch (Exception e) {
            Log.w(TAG, "Cannot finish the download notification", e);
        }
    }

    /* -------------------------------------------------------------- lifecycle */

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createChannels();
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String key = intent.getStringExtra(EXTRA_KEY);
        String title = intent.getStringExtra(EXTRA_TITLE);
        if (ACTION_FINISHED.equals(intent.getAction())) {
            synchronized (ACTIVE) {
                ACTIVE.remove(key);
            }
            boolean error = intent.getBooleanExtra(EXTRA_ERROR, false);
            String text = intent.getStringExtra(EXTRA_TEXT);
            Notification done = completionNotification(
                title == null ? "Download finished" : title, text, error);
            boolean othersActive;
            synchronized (ACTIVE) {
                othersActive = !ACTIVE.isEmpty();
            }
            if (othersActive) {
                // Keep the ongoing progress notification and post the result
                // separately, otherwise it would be overwritten immediately.
                NotificationManager manager =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (manager != null) {
                    manager.notify(completionId(key), done);
                }
                startForeground(PROGRESS_ID, progressNotification());
            } else {
                // Briefly go foreground with the result, then detach it so it
                // stays as a normal dismissible notification.
                startForeground(PROGRESS_ID, done);
                stopForeground(STOP_FOREGROUND_DETACH);
                stopSelf();
            }
            return START_NOT_STICKY;
        }

        synchronized (ACTIVE) {
            Task task = ACTIVE.get(key == null ? "default" : key);
            if (task == null) {
                task = new Task();
                ACTIVE.put(key == null ? "default" : key, task);
            }
            if (title != null) task.title = title;
            if (intent.hasExtra(EXTRA_TEXT)) task.text = intent.getStringExtra(EXTRA_TEXT);
            task.percent = intent.getIntExtra(EXTRA_PERCENT, -1);
            startForeground(PROGRESS_ID, progressNotification());
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /* ------------------------------------------------------------ notifications */

    private void createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel progressChannel = new NotificationChannel(CHANNEL_PROGRESS,
            "Downloads in progress", NotificationManager.IMPORTANCE_LOW);
        progressChannel.setDescription("Ongoing Linux environment and package installs");
        progressChannel.setShowBadge(false);
        manager.createNotificationChannel(progressChannel);
        NotificationChannel doneChannel = new NotificationChannel(CHANNEL_DONE,
            "Download results", NotificationManager.IMPORTANCE_DEFAULT);
        doneChannel.setDescription("Tells you when a download or install finished");
        manager.createNotificationChannel(doneChannel);
    }

    private Notification progressNotification() {
        String title;
        String text;
        int percent = -1;
        synchronized (ACTIVE) {
            if (ACTIVE.isEmpty()) {
                title = "Larv Code";
                text = "";
            } else if (ACTIVE.size() == 1) {
                Task task = ACTIVE.values().iterator().next();
                title = task.title == null ? "Downloading" : task.title;
                text = task.text == null ? "" : task.text;
                percent = task.percent;
            } else {
                title = ACTIVE.size() + " downloads running";
                StringBuilder sb = new StringBuilder();
                for (Task task : ACTIVE.values()) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(task.title == null ? "Download" : task.title);
                }
                text = sb.toString();
            }
        }
        boolean indeterminate = percent < 0;
        return new NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_larv_agent)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, Math.max(0, Math.min(100, percent)), indeterminate)
            .build();
    }

    private Notification completionNotification(String title, String text, boolean error) {
        return new NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_larv_agent)
            .setContentTitle(title)
            .setContentText(text == null ? "" : text)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build();
    }

    /** Stable per-task id so two results never overwrite each other. */
    private static int completionId(String key) {
        return PROGRESS_ID + 1 + (key == null ? 0 : Math.abs(key.hashCode() % 1000));
    }

    private PendingIntent openAppIntent() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch == null) launch = new Intent(this, DownloadService.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
