package net.thevpc.nuts.concurrent;

import net.thevpc.nuts.time.NDuration;

import java.time.Instant;

/**
 * Snapshot of an {@link NAttemptGuard} at the time of a call.
 *
 * @since 1.2.0
 */
public interface NAttemptGuardState {
    /**
     * @return guard id
     */
    String id();

    /**
     * @return true when attempts must be refused now
     */
    boolean locked();

    /**
     * @return remaining lock duration, null when not locked
     */
    NDuration retryAfter();

    /**
     * @return consecutive failures counted in the current window (0 right after a lock expires)
     */
    int failures();

    /**
     * @return lock deadline, null when not locked
     */
    Instant lockedUntil();

    /**
     * @return number of locks applied so far (the backoff exponent); 0 after a success,
     * a reset or a failure window without failures
     */
    int level();
}
