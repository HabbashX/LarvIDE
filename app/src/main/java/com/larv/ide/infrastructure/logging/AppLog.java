package com.larv.ide.infrastructure.logging;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Persistent background log, written to {@code files/logs/larv.log}.
 *
 * <p>Everything interesting that happens off the UI thread (package installs,
 * the embedded Linux runtime, agent turns, crashes) is appended here with a
 * timestamp, so a user or developer can see what actually happened after the
 * fact instead of relying on logcat. The file rotates at 1 MB and keeps two
 * older copies, so it can never grow without bound.
 *
 * <p>Writes are queued and flushed on one background thread; {@link #crash}
 * writes synchronously because the process is about to die.
 */
public final class AppLog {

    private static final String TAG = "AppLog";
    private static final String FILE_NAME = "larv.log";
    private static final long MAX_BYTES = 1024 * 1024;
    private static final int KEEP_OLD_FILES = 2;
    private static final int MAX_LINE_CHARS = 4000;

    private static volatile AppLog instance;

    private final File dir;
    private final File file;
    private final ExecutorService writer =
        Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "app-log");
            t.setDaemon(true);
            return t;
        });
    private final ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private final Object ioLock = new Object();

    private AppLog(File dir) {
        this.dir = dir;
        this.file = new File(dir, FILE_NAME);
    }

    /** Call once from the app (MainActivity.onCreate); safe to call again. */
    public static void init(Context context) {
        if (instance != null) return;
        synchronized (AppLog.class) {
            if (instance != null) return;
            File dir = new File(context.getApplicationContext().getFilesDir(), "logs");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                Log.w(TAG, "Cannot create " + dir);
                return;
            }
            AppLog log = new AppLog(dir);
            instance = log;
            log.info("App", "Larv Code " + appVersion(context) + " starting on Android "
                + android.os.Build.VERSION.RELEASE + " (" + android.os.Build.MODEL + ")");
            installCrashHandler();
        }
    }

    private static String appVersion(Context context) {
        try {
            android.content.pm.PackageInfo info =
                context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (Exception e) {
            return "?";
        }
    }

    private static void installCrashHandler() {
        final Thread.UncaughtExceptionHandler previous =
            Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            crash("Crash", "Uncaught exception on thread " + thread.getName(), throwable);
            if (previous != null) previous.uncaughtException(thread, throwable);
        });
    }

    /* ----- public API ---------------------------------------------------- */

    public static void d(String tag, String message) {
        write("D", tag, message, null, false);
    }

    public static void i(String tag, String message) {
        write("I", tag, message, null, false);
    }

    public static void w(String tag, String message) {
        write("W", tag, message, null, false);
    }

    public static void e(String tag, String message) {
        write("E", tag, message, null, false);
    }

    public static void e(String tag, String message, Throwable error) {
        write("E", tag, message, error, false);
    }

    /** Synchronous write used right before the process dies. */
    public static void crash(String tag, String message, Throwable error) {
        write("F", tag, message, error, true);
    }

    /** The current log file (always exists after {@link #init}). */
    public static File file() {
        AppLog log = instance;
        return log == null ? null : log.file;
    }

    /** Reads the last {@code maxLines} lines; call it off the main thread. */
    public static String tail(int maxLines) {
        AppLog log = instance;
        if (log == null) return "Logging is not initialized";
        return log.readTail(maxLines);
    }

    public static void clear() {
        AppLog log = instance;
        if (log == null) return;
        synchronized (log.ioLock) {
            log.queue.clear();
            for (File f : log.dir.listFiles()) f.delete();
        }
        log.info("App", "Log cleared");
    }

    /* ----- writing ------------------------------------------------------- */

    private static void write(String level, String tag, String message, Throwable error,
                              boolean sync) {
        if ("D".equals(level)) Log.d(tag, message);
        else if ("I".equals(level)) Log.i(tag, message);
        else if ("W".equals(level)) Log.w(tag, message);
        else if ("E".equals(level)) Log.e(tag, message);
        else Log.e(tag, message, error);
        AppLog log = instance;
        if (log == null) return;
        String line = log.formatLine(level, tag, message, error);
        if (sync) {
            log.append(line);
        } else {
            log.enqueue(line);
        }
    }

    private String formatLine(String level, String tag, String message, Throwable error) {
        StringBuilder sb = new StringBuilder();
        sb.append(new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date()))
            .append(' ').append(level).append('/').append(tag).append(": ")
            .append(message == null ? "" : message);
        if (error != null) {
            sb.append('\n').append(Log.getStackTraceString(error).trim());
        }
        String line = sb.toString();
        if (line.length() > MAX_LINE_CHARS) {
            line = line.substring(0, MAX_LINE_CHARS) + "…";
        }
        return line;
    }

    private void info(String tag, String message) {
        enqueue(formatLine("I", tag, message, null));
    }

    private void enqueue(String line) {
        queue.add(line);
        if (scheduled.compareAndSet(false, true)) {
            writer.execute(this::drain);
        }
    }

    private void drain() {
        for (;;) {
            String first = queue.poll();
            if (first == null) {
                scheduled.set(false);
                // A producer may have added a line between poll() and the
                // reset; take the flag again instead of losing it.
                if (!queue.isEmpty() && scheduled.compareAndSet(false, true)) continue;
                return;
            }
            StringBuilder batch = new StringBuilder(first).append('\n');
            String line;
            while ((line = queue.poll()) != null) batch.append(line).append('\n');
            append(batch.toString());
        }
    }

    private void append(String text) {
        synchronized (ioLock) {
            try {
                if (file.length() + text.length() > MAX_BYTES) rotate();
                try (FileOutputStream out = new FileOutputStream(file, true)) {
                    out.write(text.getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException e) {
                Log.w(TAG, "Cannot write log", e);
            }
        }
    }

    private void rotate() {
        synchronized (ioLock) {
            File oldest = new File(dir, FILE_NAME + "." + KEEP_OLD_FILES);
            if (oldest.exists()) oldest.delete();
            for (int i = KEEP_OLD_FILES - 1; i >= 1; i--) {
                File from = new File(dir, FILE_NAME + "." + i);
                if (from.exists()) from.renameTo(new File(dir, FILE_NAME + "." + (i + 1)));
            }
            if (file.exists()) file.renameTo(new File(dir, FILE_NAME + ".1"));
        }
    }

    private String readTail(int maxLines) {
        synchronized (ioLock) {
            if (!file.isFile()) return "";
            try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                String[] lines = out.toString("UTF-8").split("\n");
                int from = Math.max(0, lines.length - Math.max(1, maxLines));
                StringBuilder sb = new StringBuilder();
                for (int i = from; i < lines.length; i++) {
                    sb.append(lines[i]).append('\n');
                }
                return sb.toString();
            } catch (IOException | RuntimeException e) {
                return "Cannot read log: " + e.getMessage();
            }
        }
    }
}
