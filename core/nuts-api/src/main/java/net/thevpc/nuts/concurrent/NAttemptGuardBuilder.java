package net.thevpc.nuts.concurrent;

import net.thevpc.nuts.time.NDuration;

import java.time.Clock;

/**
 * Builder of {@link NAttemptGuard}. The configuration is not persisted: every node builds
 * the guard with its own configuration over the shared state.
 *
 * @since 1.2.0
 */
public interface NAttemptGuardBuilder {
    /**
     * @param id guard id (for instance {@code "2fa:" + userId})
     * @return this builder
     */
    NAttemptGuardBuilder id(String id);

    /**
     * @param maxFailures consecutive failures that trigger a lock, at least 1 (default 5)
     * @return this builder
     */
    NAttemptGuardBuilder maxFailures(int maxFailures);

    /**
     * @param baseLock duration of the first lock (default 30 seconds)
     * @return this builder
     */
    NAttemptGuardBuilder baseLock(NDuration baseLock);

    /**
     * @param multiplier growth factor of successive locks, at least 1 (default 2)
     * @return this builder
     */
    NAttemptGuardBuilder multiplier(double multiplier);

    /**
     * @param maxLock cap of a single lock (default 1 hour; null = no cap)
     * @return this builder
     */
    NAttemptGuardBuilder maxLock(NDuration maxLock);

    /**
     * @param failureWindow failures (and lock escalation) are forgotten after this long without
     *                      a failure; null (default) = never forgotten, only a success resets
     * @return this builder
     */
    NAttemptGuardBuilder failureWindow(NDuration failureWindow);

    /**
     * @param clock time source (default {@link Clock#systemUTC()}); with a shared store all
     *              nodes are assumed to have synchronised clocks (NTP)
     * @return this builder
     */
    NAttemptGuardBuilder clock(Clock clock);

    /**
     * @return the guard
     */
    NAttemptGuard build();
}
