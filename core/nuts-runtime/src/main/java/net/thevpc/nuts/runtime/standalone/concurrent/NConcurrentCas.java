package net.thevpc.nuts.runtime.standalone.concurrent;

import java.util.concurrent.ThreadLocalRandom;

/**
 * The single optimistic-concurrency mechanism used by the stateful concurrent tools:
 * {@code load -> compute -> store.compareAndSave(next, loadedVersion)}, retried a bounded
 * number of times with a small jittered pause. What happens on exhaustion is the tool's
 * policy (guards fail closed, executors throw).
 */
public final class NConcurrentCas {
    /**
     * default number of attempts before giving up
     */
    public static final int DEFAULT_ATTEMPTS = 10;

    private NConcurrentCas() {
    }

    /**
     * Jittered pause before the next attempt: 0..min(2^attempt, 32) ms (attempt 0 = no pause).
     *
     * @param attempt 0-based index of the attempt that just failed
     * @return false if the thread was interrupted (the caller should stop retrying)
     */
    public static boolean backoff(int attempt) {
        if (attempt <= 0) {
            Thread.yield();
            return !Thread.currentThread().isInterrupted();
        }
        int max = Math.min(1 << Math.min(attempt, 5), 32);
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(max + 1));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
