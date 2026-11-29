package net.thevpc.nuts.concurrent;

/**
 * Storage of {@link NAttemptGuardModel}s. A store shared by several nodes (for instance the
 * JDBC one) makes the guard hold cluster-wide.
 *
 * @since 1.2.0
 */
public interface NAttemptGuardStore {
    /**
     * @param id guard id
     * @return the stored state (with its version), or null when none
     */
    NAttemptGuardModel load(String id);

    /**
     * Atomically stores {@code next} iff the stored version equals {@code expectedVersion};
     * same contract as {@link NRateLimitValueStore#compareAndSave(NRateLimitValueModel, long)}:
     * false on a version conflict (nothing written), the stored version becomes
     * {@code expectedVersion + 1} on success, a missing entry has version 0 and of two
     * concurrent creations exactly one succeeds.
     *
     * @param next            state to store
     * @param expectedVersion the version {@code next} is based on
     * @return true if stored
     */
    boolean compareAndSave(NAttemptGuardModel next, long expectedVersion);

    /**
     * @param id guard id
     * @return true if something was deleted
     */
    boolean delete(String id);
}
