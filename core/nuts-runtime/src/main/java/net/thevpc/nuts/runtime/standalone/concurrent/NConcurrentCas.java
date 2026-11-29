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

    private static final int STRIPES = 64;
    private static final Object[] LOCKS = new Object[STRIPES];

    static {
        for (int i = 0; i < STRIPES; i++) {
            LOCKS[i] = new Object();
        }
    }

    private NConcurrentCas() {
    }

    /**
     * Node-local striped lock for one id of one store. It only keeps this JVM's threads from
     * colliding on the same row (a collision costs a failed compare-and-save and a retry, and
     * enough of them make a tool fail closed); it is never what makes a decision correct across
     * nodes. Unlike {@code synchronized(store)} it does not serialise unrelated ids behind one
     * database round trip.
     *
     * @param store the store (identity matters: two stores may hold the same id)
     * @param id    the row id
     * @return the monitor to synchronize on
     */
    public static Object localLock(Object store, String id) {
        int h = System.identityHashCode(store) * 31 + (id == null ? 0 : id.hashCode());
        h ^= (h >>> 16);
        return LOCKS[h & (STRIPES - 1)];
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
