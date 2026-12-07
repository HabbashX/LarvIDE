package com.larv.ide.infrastructure.agent;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Small retry helper shared by the provider clients: transient network errors
 * and busy servers (429, 5xx) are retried with exponential backoff, honoring
 * {@code Retry-After}. Cancelling the run wakes a pending sleep immediately.
 */
final class RetrySupport {

    static final int MAX_ATTEMPTS = 3;

    private RetrySupport() {
    }

    static boolean retryableStatus(int code) {
        return code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
    }

    static long backoffMillis(int attempt, String retryAfterSeconds) {
        if (retryAfterSeconds != null) {
            try {
                long seconds = Long.parseLong(retryAfterSeconds.trim());
                if (seconds > 0) return Math.min(30_000L, seconds * 1000L);
            } catch (NumberFormatException ignored) {
            }
        }
        // 1 s, 2 s, 4 s … capped at 8 s.
        return Math.min(8_000L, 1_000L << Math.max(0, attempt - 1));
    }

    /** Sleeps in short slices so a cancel does not wait for the full delay. */
    static void sleep(long millis, AtomicBoolean cancelled) {
        long end = System.currentTimeMillis() + Math.max(0, millis);
        while (cancelled == null || !cancelled.get()) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) return;
            try {
                Thread.sleep(Math.min(200, left));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
