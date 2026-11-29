package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NAttemptGuard;
import net.thevpc.nuts.concurrent.NAttemptGuardModel;
import net.thevpc.nuts.concurrent.NAttemptGuardState;
import net.thevpc.nuts.concurrent.NAttemptGuardStore;
import net.thevpc.nuts.elem.NElement;

import java.time.Clock;

/**
 * Attempt guard over a store. All decision state is in the store; every mutation is a
 * {@code load -> compute -> compareAndSave} loop (see {@link NConcurrentCas}).
 */
class NAttemptGuardImpl implements NAttemptGuard {
    /**
     * hard cap of attempts for {@link #recordFailure()}: a failure must never be dropped
     * silently, so it retries much longer than the generic default before failing closed
     */
    static final int FAILURE_MAX_ATTEMPTS = 200;
    private final String id;
    private final NAttemptGuardStore store;
    private final int maxFailures;
    private final long baseLockMs;
    private final double multiplier;
    /**
     * -1 = no cap
     */
    private final long maxLockMs;
    /**
     * -1 = never forget
     */
    private final long windowMs;
    private final Clock clock;

    NAttemptGuardImpl(String id, NAttemptGuardStore store, int maxFailures, long baseLockMs, double multiplier, long maxLockMs, long windowMs, Clock clock) {
        this.id = id;
        this.store = store;
        this.maxFailures = maxFailures;
        this.baseLockMs = baseLockMs;
        this.multiplier = multiplier;
        this.maxLockMs = maxLockMs;
        this.windowMs = windowMs;
        this.clock = clock;
    }

    @Override
    public String id() {
        return id;
    }

    /**
     * duration of the n-th lock (n >= 1): min(base * multiplier^(n-1), maxLock), overflow-safe
     */
    long lockDurationMs(int level) {
        double d = baseLockMs * Math.pow(multiplier, Math.max(0, level - 1));
        double cap = maxLockMs >= 0 ? maxLockMs : (double) (Long.MAX_VALUE / 4);
        if (Double.isNaN(d) || d > cap) {
            d = cap;
        }
        return (long) d;
    }

    /**
     * the state as seen at {@code now}: expired locks and quiet windows applied (not persisted)
     */
    private NAttemptGuardModel effective(NAttemptGuardModel stored, long now) {
        NAttemptGuardModel m = stored == null ? new NAttemptGuardModel(id) : stored.copy();
        if (m.lockedUntil() > 0 && now >= m.lockedUntil()) {
            // lock served: a new series of maxFailures starts, escalation level kept
            m.lockedUntil(0).failures(0);
        }
        if (windowMs > 0 && m.lockedUntil() == 0) {
            // quiet period counted from the last failure or from the end of the last lock
            long lastEvent = Math.max(m.lastFailureAt(), stored == null ? 0 : stored.lockedUntil());
            if (lastEvent > 0 && now - lastEvent >= windowMs) {
                m.failures(0).level(0).lastFailureAt(0);
            }
        }
        return m;
    }

    private NAttemptGuardState toState(NAttemptGuardModel m, long now) {
        return new NAttemptGuardStateImpl(id, m.failures(), m.level(), m.lockedUntil(), now);
    }

    @Override
    public NAttemptGuardState check() {
        long now = clock.millis();
        return toState(effective(store.load(id), now), now);
    }

    @Override
    public NAttemptGuardState recordFailure() {
        for (int attempt = 0; attempt < FAILURE_MAX_ATTEMPTS; attempt++) {
            long now = clock.millis();
            NAttemptGuardModel stored = store.load(id);
            NAttemptGuardModel m = effective(stored, now);
            if (m.lockedUntil() > now) {
                // deliberate: failures while locked neither extend nor escalate the lock
                return toState(m, now);
            }
            m.failures(m.failures() + 1).lastFailureAt(now).lastAccess(now);
            if (m.failures() >= maxFailures) {
                m.level(m.level() + 1);
                m.lockedUntil(now + lockDurationMs(m.level()));
            }
            if (store.compareAndSave(m, stored == null ? 0 : stored.version())) {
                return toState(m, now);
            }
            NConcurrentCas.backoff(Math.min(attempt, 5));
        }
        // fail closed: the failure could not be recorded; report locked for one base period
        long now = clock.millis();
        NAttemptGuardModel m = effective(store.load(id), now);
        return new NAttemptGuardStateImpl(id, m.failures(), m.level(), Math.max(m.lockedUntil(), now + baseLockMs), now);
    }

    @Override
    public NAttemptGuardState recordSuccess() {
        for (int attempt = 0; attempt < FAILURE_MAX_ATTEMPTS; attempt++) {
            long now = clock.millis();
            NAttemptGuardModel stored = store.load(id);
            if (stored == null || (stored.failures() == 0 && stored.level() == 0 && stored.lockedUntil() == 0)) {
                return toState(new NAttemptGuardModel(id), now);
            }
            // written through CAS (not deleted): a delete + re-create could restart at a version
            // a stale writer still holds (ABA)
            NAttemptGuardModel m = new NAttemptGuardModel(id).lastAccess(now);
            if (store.compareAndSave(m, stored.version())) {
                return toState(m, now);
            }
            NConcurrentCas.backoff(Math.min(attempt, 5));
        }
        // conservative: the reset could not be committed, report the stored state unchanged
        return check();
    }

    @Override
    public void reset() {
        recordSuccess();
    }

    @Override
    public void close() {
        // nothing to release; the persistent state is deliberately kept
    }

    @Override
    public NElement describe() {
        NAttemptGuardModel m = store.load(id);
        return (m == null ? new NAttemptGuardModel(id) : m).describe();
    }

    @Override
    public String toString() {
        return "AttemptGuard{" + id + ", maxFailures=" + maxFailures + ", baseLock=" + baseLockMs
                + "ms, multiplier=" + multiplier + ", maxLock=" + maxLockMs + "ms, window=" + windowMs + "ms}";
    }
}
