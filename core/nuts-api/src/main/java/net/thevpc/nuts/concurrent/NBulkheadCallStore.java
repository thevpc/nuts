package net.thevpc.nuts.concurrent;

/**
 * Storage interface for {@link NBulkheadCallModel} instances.
 * <p>
 * A bulkhead call store provides persistent or transient access to the
 * configuration and state of bulkhead calls, allowing them to be loaded,
 * saved, and managed by {@link NBulkheadCallFactory} implementations.
 *
 * @since 0.8.8
 */
public interface NBulkheadCallStore {

    /**
     * Loads the {@link NBulkheadCallModel} for the given identifier.
     *
     * @param id identifier of the bulkhead call
     * @return the loaded model, or {@code null} if no such model exists
     */
    NBulkheadCallModel load(String id);


    /**
     * Saves the given {@link NBulkheadCallModel}.
     * Implementations may persist or cache the model depending on the backend strategy.
     *
     * @param model the model to save
     */
    void save(NBulkheadCallModel model);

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
    default boolean compareAndSave(NBulkheadCallModel next, long expectedVersion) {
        save(next);
        return true;
    }

    /**
     * delete a by its identifier.
     * @param id id
     * @return true if deleted
     */
    boolean delete(String id);
}
