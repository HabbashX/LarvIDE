package com.larv.ide.infrastructure.install;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;
import com.larv.ide.infrastructure.run.backend.embedded.TermuxPackageInstaller;

import java.util.ArrayList;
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
        private final List<String> log = Collections.synchronizedList(new ArrayList<>());
        private volatile State state = State.QUEUED;
        private volatile int percent;
        private volatile String detail = "Queued";

        Job(int id, String title, List<String> packages) {
            this.id = id;
            this.title = title;
            this.packages = Collections.unmodifiableList(new ArrayList<>(packages));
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
        List<String> names = new ArrayList<>();
        for (String name : packageNames) {
            if (name != null && !name.trim().isEmpty()) names.add(name.trim());
        }
        Job job = new Job(nextId.getAndIncrement(), titleFor(names), names);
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

    private void run(Job job) {
        job.state = State.RUNNING;
        job.detail = "Starting…";
        job.percent = 0;
        notifyDispatch();
        EmbeddedLinuxBackend target = backend;
        if (target == null) {
            fail(job, "Linux runtime is not ready");
            return;
        }
        TermuxPackageInstaller installer =
            new TermuxPackageInstaller(appContext, target);
        try {
            int exit = installer.install(
                job.getPackages(),
                job::appendLog,
                (percent, label) -> {
                    job.percent = Math.max(0, Math.min(100, percent));
                    job.detail = label;
                    notifyDispatch();
                });
            if (exit == 0) {
                job.state = State.SUCCESS;
                job.percent = 100;
                job.detail = job.getPackages().size() == 1
                    ? job.getPackages().get(0) + " installed"
                    : job.getPackages().size() + " packages installed";
            } else {
                job.state = State.FAILED;
                job.detail = "Finished with errors (exit " + exit + ")";
            }
        } catch (Exception e) {
            Log.w(TAG, "Install failed for " + job.getPackages(), e);
            fail(job, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            return;
        }
        notifyDispatch();
    }

    private void fail(Job job, String message) {
        job.state = State.FAILED;
        job.detail = "Failed: " + message;
        job.appendLog(job.detail);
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
