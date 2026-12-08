package com.larv.ide.infrastructure.install;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.larv.ide.infrastructure.run.backend.ExecRequest;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.TermuxPackageInstaller;
import com.larv.ide.infrastructure.setup.SetupConfig;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Owns package installs that outlive the dialog that started them.
 *
 * <p>Everything runs on one background thread so two dpkg invocations can never
 * overlap. The Downloads panel observes {@link Job} snapshots; closing the
 * package browser only closes the sheet, not the install.
 */
public final class PackageInstallManager {

    private static final String TAG = "PackageInstall";
    private static final int MAX_JOBS = 24;
    private static final int MAX_LOG_LINES = 160;

    public enum State { QUEUED, RUNNING, SUCCESS, FAILED }

    public interface Listener {
        void onDownloadsChanged();
    }

    public interface JobStartedListener {
        void onJobStarted(Job job);
    }

    public static final class Job {
        private final int id;
        private final String title;
        private final List<String> packages;
        /** Optional shell command run after the packages are in place (pip/npm). */
        private final String command;
        /** Optional pref key set when a command-based LSP install succeeds. */
        private final String flagKey;
        /** Optional binary that must exist after the command (e.g. pylsp). */
        private final String verifyBinary;
        private final List<String> log = Collections.synchronizedList(new ArrayList<>());
        private volatile State state = State.QUEUED;
        private volatile int percent;
        private volatile String detail = "Queued";

        Job(int id, String title, List<String> packages, String command, String flagKey,
            String verifyBinary) {
            this.id = id;
            this.title = title;
            this.packages = Collections.unmodifiableList(new ArrayList<>(packages));
            this.command = command;
            this.flagKey = flagKey;
            this.verifyBinary = verifyBinary;
        }

        public int getId() { return id; }
        public String getTitle() { return title; }
        public List<String> getPackages() { return packages; }
        public State getState() { return state; }
        public int getPercent() { return percent; }
        public String getDetail() { return detail; }

        public boolean isRunning() {
            return state == State.QUEUED || state == State.RUNNING;
        }

        public String getLastLog() {
            synchronized (log) {
                for (int i = log.size() - 1; i >= 0; i--) {
                    String line = log.get(i).trim();
                    if (!line.isEmpty()) return line;
                }
            }
            return "";
        }

        public List<String> getLog() {
            synchronized (log) {
                return new ArrayList<>(log);
            }
        }

        void appendLog(String line) {
            if (line == null) return;
            String[] parts = line.split("\\r?\\n");
            synchronized (log) {
                for (String part : parts) {
                    if (part.trim().isEmpty()) continue;
                    log.add(part);
                }
                while (log.size() > MAX_LOG_LINES) log.remove(0);
            }
        }
    }

    private static volatile PackageInstallManager instance;

    public static PackageInstallManager get(Context context) {
        PackageInstallManager local = instance;
        if (local == null) {
            synchronized (PackageInstallManager.class) {
                local = instance;
                if (local == null) {
                    local = new PackageInstallManager(context.getApplicationContext());
                    instance = local;
                }
            }
        }
        return local;
    }

    private final Context appContext;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Job> jobs = new CopyOnWriteArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicInteger nextId = new AtomicInteger(1);
    private volatile EmbeddedLinuxBackend backend;
    private volatile JobStartedListener jobStartedListener;
    private boolean dispatchScheduled;

    private PackageInstallManager(Context appContext) {
        this.appContext = appContext;
    }

    public void setBackend(EmbeddedLinuxBackend backend) {
        this.backend = backend;
    }

    public void setJobStartedListener(JobStartedListener listener) {
        this.jobStartedListener = listener;
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public List<Job> jobs() {
        return new ArrayList<>(jobs);
    }

    /** Remove every completed/failed job; running installs are left alone. */
    public void clearFinished() {
        for (int i = jobs.size() - 1; i >= 0; i--) {
            if (!jobs.get(i).isRunning()) jobs.remove(i);
        }
        notifyDispatch();
    }

    public Job enqueue(List<String> packageNames) {
        List<String> names = normalize(packageNames);
        return enqueue(titleFor(names), names, null, null, null);
    }

    /**
     * Queue a background install. When {@code command} is non-null it runs
     * inside the prefix after the packages are installed — this is how pip and
     * npm language servers are set up, since Termux has no dpkg package for
     * them. Only one job runs at a time.
     */
    public Job enqueue(String title, List<String> packageNames, String command,
                       String flagKey, String verifyBinary) {
        List<String> names = normalize(packageNames);
        Job job = new Job(nextId.getAndIncrement(), title, names, command, flagKey,
            verifyBinary);
        jobs.add(0, job); // newest first
        prune();
        notifyDispatch();
        JobStartedListener started = jobStartedListener;
        if (started != null) {
            mainHandler.post(() -> started.onJobStarted(job));
        }
        executor.execute(() -> run(job));
        return job;
    }

    private static List<String> normalize(List<String> packageNames) {
        List<String> names = new ArrayList<>();
        if (packageNames == null) return names;
        for (String name : packageNames) {
            if (name != null && !name.trim().isEmpty()) names.add(name.trim());
        }
        return names;
    }

    private void run(Job job) {
        job.state = State.RUNNING;
        job.detail = "Starting…";
        job.percent = 0;
        notifyDispatch();
        com.larv.ide.infrastructure.logging.AppLog.i("Packages",
            "Install started: " + job.getPackages() + " (" + job.getTitle() + ")");
        DownloadService.started(appContext, downloadKey(job), job.getTitle());
        try {
        EmbeddedLinuxBackend target = backend;
        if (target == null) {
            fail(job, "Linux runtime is not ready");
            return;
        }
        TermuxPackageInstaller installer =
            new TermuxPackageInstaller(appContext, target);
        try {
            int exit;
            if (job.getPackages().isEmpty()) {
                exit = 0;
            } else {
                exit = installer.install(
                    job.getPackages(),
                    line -> {
                        job.appendLog(line);
                        com.larv.ide.infrastructure.logging.AppLog.i("Packages",
                            line.trim());
                    },
                    (percent, label) -> {
                        job.percent = Math.max(0, Math.min(100, percent));
                        job.detail = label;
                        DownloadService.progress(appContext, downloadKey(job),
                            job.getTitle(), label, job.percent);
                        notifyDispatch();
                    });
            }
            if (exit != 0) {
                com.larv.ide.infrastructure.logging.AppLog.w("Packages",
                    "dpkg exited " + exit + " for " + job.getPackages());
                job.state = State.FAILED;
                job.detail = "Finished with errors (exit " + exit + ")";
                notifyDispatch();
                return;
            }
            if (job.command != null) {
                job.detail = "Configuring " + job.title + "…";
                job.percent = Math.max(job.percent, 88);
                notifyDispatch();
                int commandExit = runCommand(target, job);
                if (commandExit != 0) {
                    job.state = State.FAILED;
                    job.detail = "Finished with errors (exit " + commandExit + ")";
                    notifyDispatch();
                    return;
                }
            }
            if (job.verifyBinary != null
                && !verifyBinaryInRuntime(target, job.verifyBinary)) {
                fail(job, job.verifyBinary + " was not installed");
                return;
            }
            job.state = State.SUCCESS;
            job.percent = 100;
            job.detail = job.getPackages().isEmpty()
                ? job.title + " ready"
                : (job.getPackages().size() == 1
                    ? job.getPackages().get(0) + " installed"
                    : job.getPackages().size() + " packages installed");
            com.larv.ide.infrastructure.logging.AppLog.i("Packages", job.detail);
            markInstalled(job);
        } catch (Exception e) {
            Log.w(TAG, "Install failed for " + job.getPackages(), e);
            fail(job, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            return;
        }
        notifyDispatch();
        } finally {
            boolean ok = job.state == State.SUCCESS;
            DownloadService.finished(appContext, downloadKey(job),
                ok ? job.title + " installed" : job.title + " failed",
                job.detail, !ok);
        }
    }

    private static String downloadKey(Job job) {
        return "package-" + job.id;
    }

    /**
     * Checks a binary inside the Linux environment instead of on the host.
     *
     * <p>Termux packages link binaries with guest-absolute targets such as
     * {@code /data/data/com.termux/files/usr/lib/jvm/...}; on the host those
     * links point nowhere, so a {@code File.isFile()} check reported working
     * tools (javac from openjdk) as missing. If the tool is still not on PATH,
     * a JDK tool shipped under {@code $PREFIX/lib/jvm/*}{@code /bin} is linked
     * into {@code $PREFIX/bin} once. Safe for any binary name.</p>
     */
    private boolean verifyBinaryInRuntime(EmbeddedLinuxBackend target, String binary) {
        if (binary == null || !binary.matches("[A-Za-z0-9._-]+")) return false;
        String script = "export PATH=\"$PREFIX/bin:$PATH\"; "
            + "command -v " + binary + " >/dev/null 2>&1 || "
            + "for f in \"$PREFIX\"/lib/jvm/*/bin/" + binary + "; do "
            + "[ -x \"$f\" ] && ln -sf \"$f\" \"$PREFIX/bin/" + binary + "\" && break; done; "
            + "command -v " + binary + " >/dev/null 2>&1";
        final boolean[] found = {false};
        try {
            target.executeCapture(
                new ExecRequest(Arrays.asList("bash", "-c", script), null, false),
                new EmbeddedLinuxBackend.OutputSink() {
                    @Override public void onStdout(byte[] data, int len) { }
                    @Override public void onStderr(byte[] data, int len) { }
                    @Override public void onExit(int exitCode) { found[0] = exitCode == 0; }
                });
        } catch (Exception e) {
            Log.w(TAG, "Could not verify " + binary + " in the Linux environment", e);
            return false;
        }
        return found[0];
    }

    /** Run a post-install shell command inside the prefix, streaming its log. */
    private int runCommand(EmbeddedLinuxBackend target, Job job) {
        try {
            return target.executeCapture(
                new ExecRequest(Arrays.asList("bash", "-c", job.command), null, false),
                new EmbeddedLinuxBackend.OutputSink() {
                    @Override public void onStdout(byte[] data, int len) {
                        job.appendLog(new String(data, 0, len, StandardCharsets.UTF_8));
                    }
                    @Override public void onStderr(byte[] data, int len) {
                        job.appendLog(new String(data, 0, len, StandardCharsets.UTF_8));
                    }
                    @Override public void onExit(int code) { }
                });
        } catch (Exception e) {
            job.appendLog(e.getMessage() == null ? e.toString() : e.getMessage());
            return -1;
        }
    }

    /** Remember successful installs so the UI stops offering them again. */
    private void markInstalled(Job job) {
        SharedPreferences prefs = appContext.getSharedPreferences("larv_ide",
            Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit();
        for (String pkg : job.getPackages()) {
            editor.putBoolean(SetupConfig.toolchainFlag(pkg), true);
        }
        if (job.flagKey != null) {
            editor.putBoolean(SetupConfig.installFlag(job.flagKey), true);
        }
        editor.apply();
    }

    private void fail(Job job, String message) {
        job.state = State.FAILED;
        job.detail = "Failed: " + message;
        job.appendLog(job.detail);
        com.larv.ide.infrastructure.logging.AppLog.e("Packages",
            job.getTitle() + " failed: " + message);
        notifyDispatch();
    }

    private void prune() {
        int finished = 0;
        for (int i = 0; i < jobs.size(); i++) {
            if (!jobs.get(i).isRunning()) finished++;
        }
        for (int i = jobs.size() - 1; i >= 0 && (jobs.size() > MAX_JOBS || finished > MAX_JOBS);
             i--) {
            Job job = jobs.get(i);
            if (!job.isRunning() && jobs.size() > 1) {
                jobs.remove(i);
                finished--;
            }
        }
    }

    private static String titleFor(List<String> names) {
        if (names.isEmpty()) return "Package install";
        if (names.size() == 1) return names.get(0);
        if (names.size() <= 3) return String.join(", ", names);
        return names.size() + " packages";
    }

    /** Coalesce bursts of progress updates into one UI refresh. */
    private void notifyDispatch() {
        if (dispatchScheduled) return;
        dispatchScheduled = true;
        mainHandler.postDelayed(() -> {
            dispatchScheduled = false;
            for (Listener listener : listeners) {
                try {
                    listener.onDownloadsChanged();
                } catch (RuntimeException e) {
                    Log.w(TAG, "Downloads listener failed", e);
                }
            }
        }, 120);
    }
}
