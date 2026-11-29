package net.thevpc.nuts.concurrent;

/**
 * Storage interface for once values.
 * <p>
 * Provides methods to persist and retrieve {@link NOnceValueModel} instances
 * by their unique identifier.
 *
 * @since 0.8.6
 */
public interface NOnceValueStore {

    /**
     * Load a once value model by its unique identifier.
     *
     * @param id the identifier of the once value
     * @return the {@link NOnceValueModel} corresponding to the given id,
     *         or {@code null} if not found
     */
    NOnceValueModel load(String id);

    /**
     * Save a once value model.
     * <p>
     * This may insert a new record or update an existing one in the underlying store.
     *
     * @param value the {@link NOnceValueModel} to save
     */
    void save(NOnceValueModel value);

    /**
     * Atomically stores {@code next} iff the stored version equals {@code expectedVersion}.
     * Same contract as {@link NRateLimitValueStore#compareAndSave(NRateLimitValueModel, long)}:
     * false on a version conflict (nothing written); on success the stored version becomes
     * {@code expectedVersion + 1}; a missing entry has version 0 and of two concurrent
     * creations exactly one succeeds. The default keeps the pre-1.2 behaviour for third-party
     * stores ({@code save(next); return true}), correct only when a single JVM uses the store.
     *
     * @param next            state to store
     * @param expectedVersion version {@code next} is based on
     * @return true if stored
     * @since 1.2.0
     */
    default boolean compareAndSave(NOnceValueModel next, long expectedVersion) {
        save(next);
        return true;
    }

    /**
     * delete its identifier.
     * @param id id
     * @return true if deleted
     */
    boolean delete(String id);
}
