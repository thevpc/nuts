package net.thevpc.nuts.concurrent;

/**
 * Defines a persistence mechanism for saga instances.
 * <p>
 * Implementations of this interface are responsible for storing and retrieving
 * the state of a saga, represented by {@link NSagaModel}. This allows sagas
 * to survive application restarts or be shared across nodes in a distributed system.
 *
 * @since 0.8.7
 */
public interface NSagaStore {
    /**
     * Loads a saga instance by its unique identifier.
     *
     * @param id the unique identifier of the saga
     * @return the {@link NSagaModel} corresponding to the given ID,
     *         or {@code null} if no saga is found
     */
    NSagaModel load(String id);


    /**
     * Saves or updates a saga instance.
     * <p>
     * This method should persist all necessary information, including the
     * saga context, node tree, and execution state.
     *
     * @param value the {@link NSagaModel} to persist
     */
    void save(NSagaModel value);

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
    default boolean compareAndSave(NSagaModel next, long expectedVersion) {
        save(next);
        return true;
    }

    boolean delete(String id);
}
