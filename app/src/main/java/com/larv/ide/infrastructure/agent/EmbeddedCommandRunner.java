package com.larv.ide.infrastructure.agent;

import android.os.Build;

import com.larv.ide.infrastructure.run.backend.ExecRequest;
import com.larv.ide.infrastructure.run.backend.embedded.EmbeddedLinuxBackend;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Runs agent commands through the app's embedded Linux runtime (Termux
 * prefix + proot), with the project folder as working directory.
 *
 * <p>Output is capped so a runaway build log cannot fill the context, stdin is
 * closed (commands must be non-interactive), and the process is killed when
 * the timeout expires.
 */
public final class EmbeddedCommandRunner implements CommandRunner {

    private static final int MAX_OUTPUT_BYTES = 24_000;
    private static final int MAX_LIVE_LINES = 400;

    private final EmbeddedLinuxBackend backend;
    private final String workdir;
    private final java.util.function.BooleanSupplier cancelled;

    public EmbeddedCommandRunner(EmbeddedLinuxBackend backend, String workdir) {
        this(backend, workdir, () -> false);
    }

    public EmbeddedCommandRunner(EmbeddedLinuxBackend backend, String workdir,
                                 java.util.function.BooleanSupplier cancelled) {
        this.backend = backend;
        this.workdir = workdir;
        this.cancelled = cancelled;
    }

    @Override
    public Result run(String command, long timeoutMs, Consumer<String> liveOutput)
            throws Exception {
        Process process;
        try {
            process = backend.openCommandProcess(new ExecRequest(
                Arrays.asList("/bin/bash", "-c", command), workdir, false));
        } catch (com.larv.ide.infrastructure.run.backend.BackendUnavailableException e) {
            throw new IllegalStateException("The Linux environment is not installed. "
                + "Download it from Settings \u2192 Linux Environment, then retry.");
        }
        // Non-interactive: make anything that reads stdin see EOF instead of hanging.
        try {
            process.getOutputStream().close();
        } catch (Exception ignored) {
        }

        Collector collector = new Collector(MAX_OUTPUT_BYTES, liveOutput);
        Thread pump = new Thread(() -> collector.pump(process.getInputStream()),
            "agent-cmd-output");
        pump.setDaemon(true);
        pump.start();

        final int[] exit = {-1};
        Thread waiter = new Thread(() -> {
            try {
                exit[0] = process.waitFor();
            } catch (Exception ignored) {
            }
        }, "agent-cmd-wait");
        waiter.setDaemon(true);
        waiter.start();

        long deadline = System.currentTimeMillis() + Math.max(1000, timeoutMs);
        boolean aborted = false;
        while (waiter.isAlive()) {
            if (System.currentTimeMillis() >= deadline) break;
            if (cancelled.getAsBoolean()) {
                aborted = true;
                break;
            }
            waiter.join(250);
        }
        boolean timedOut = waiter.isAlive() && !aborted;
        if (waiter.isAlive()) {
            process.destroy();
            waiter.join(3000);
            if (waiter.isAlive() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                process.destroyForcibly();
            }
        }
        pump.join(2000);
        collector.flush();
        return new Result(exit[0], collector.text(), collector.truncated(), timedOut, aborted);
    }

    /** Collects capped output and forwards complete lines for live display. */
    private static final class Collector {
        private final int maxBytes;
        private final Consumer<String> live;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final StringBuilder pending = new StringBuilder();
        private boolean truncated;
        private int liveLines;

        Collector(int maxBytes, Consumer<String> live) {
            this.maxBytes = maxBytes;
            this.live = live;
        }

        void pump(InputStream in) {
            byte[] chunk = new byte[4096];
            try {
                int n;
                while ((n = in.read(chunk)) > 0) {
                    append(chunk, n);
                }
            } catch (Exception ignored) {
            }
        }

        synchronized void append(byte[] data, int len) {
            int room = maxBytes - buffer.size();
            if (room > 0) buffer.write(data, 0, Math.min(room, len));
            if (len > Math.max(0, room)) truncated = true;

            pending.append(new String(data, 0, len, StandardCharsets.UTF_8));
            int nl;
            while ((nl = pending.indexOf("\n")) >= 0) {
                String line = pending.substring(0, nl + 1);
                pending.delete(0, nl + 1);
                emit(line);
            }
        }

        synchronized void flush() {
            if (pending.length() > 0) {
                emit(pending.toString());
                pending.setLength(0);
            }
        }

        private void emit(String line) {
            if (live == null) return;
            if (truncated || liveLines >= MAX_LIVE_LINES) return;
            liveLines++;
            live.accept(line);
        }

        synchronized String text() {
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        }

        synchronized boolean truncated() {
            return truncated;
        }
    }
}
