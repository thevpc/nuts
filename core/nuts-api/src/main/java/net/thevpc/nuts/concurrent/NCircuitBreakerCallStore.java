package net.thevpc.nuts.concurrent;

/**
 * Store interface for persisting and retrieving {@link NCircuitBreakerCall} state.
 * <p>
 * An {@code NCircuitBreakerCallStore} provides a mechanism to load and save
 * the state of circuit-breaker calls. This allows circuit breakers to
 * maintain continuity across application restarts or distributed environments.
 * </p>
 *
 * <p>
 * Typical usage:
 * <pre>{@code
 * NCircuitBreakerCallStore store = ...;
 * NCircuitBreakerCallModel model = store.load("taskId");
 *
 * // Update state
 * model.setLastExecutionTimestamp(System.currentTimeMillis());
 * store.save(model);
 * }</pre>
 * </p>
 *
 * <p>
 * Implementations can persist state in memory, databases, files, or distributed
 * caches depending on the needs of the application.
 * </p>
 *
 * @since 0.8.7
 */
public interface NCircuitBreakerCallStore {
    /**
     * Loads the state of a circuit-breaker call by its identifier.
     *
     * @param id the unique identifier of the circuit-breaker call
     * @return the corresponding {@link NCircuitBreakerCallModel}, or {@code null} if not found
     */
    NCircuitBreakerCallModel load(String id);


    /**
     * Saves the state of a circuit-breaker call.
     *
     * @param value the model containing the state to persist
     */
    void save(NCircuitBreakerCallModel value);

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
    default boolean compareAndSave(NCircuitBreakerCallModel next, long expectedVersion) {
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
