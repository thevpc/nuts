package net.thevpc.nuts.concurrent;

/**
 * Store interface for persisting and retrieving {@link NRetryCallModel} instances.
 * <p>
 * This abstraction allows retry call state to be saved and restored, enabling
 * persistence across application restarts or distributed systems.
 *
 * @since 0.8.7
 */
public interface NRetryCallStore {

    /**
     * Loads a retry call model by its identifier.
     *
     * @param id the unique identifier of the retry call
     * @return the corresponding {@link NRetryCallModel}, or {@code null} if not found
     */
    NRetryCallModel load(String id);


    /**
     * Saves the given retry call model to the store.
     * <p>
     * This method should update the stored state if a model with the same ID already exists,
     * or create a new entry otherwise.
     *
     * @param value the {@link NRetryCallModel} to persist
     */
    void save(NRetryCallModel value);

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
    default boolean compareAndSave(NRetryCallModel next, long expectedVersion) {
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
