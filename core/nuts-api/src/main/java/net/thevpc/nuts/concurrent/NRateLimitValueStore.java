package net.thevpc.nuts.concurrent;

/**
 * Storage interface for {@link NRateLimitValueModel} instances.
 * <p>
 * Provides basic persistence operations to load and save rate-limit
 * values, allowing rate-limit state to be maintained across JVM restarts
 * or shared between multiple nodes in a distributed system.
 *
 * @since 0.8.7
 */
public interface NRateLimitValueStore {

    /**
     * Loads a {@link NRateLimitValueModel} by its unique identifier.
     *
     * @param id the identifier of the rate-limit value
     * @return the loaded {@link NRateLimitValueModel}, or {@code null} if not found
     */
    NRateLimitValueModel load(String id);

    /**
     * Saves a {@link NRateLimitValueModel} instance.
     * <p>
     * This should persist the current state of the rate-limit value,
     * including its rules and last access time.
     *
     * @param model the rate-limit value model to save
     */
    void save(NRateLimitValueModel model);

    /**
     * delete its identifier.
     * @param id id
     * @return true if deleted
     */
    boolean delete(String id);

    /**
     * Atomically stores {@code next} if and only if the currently stored version of
     * {@code next.id()} equals {@code expectedVersion} (optimistic concurrency, compare-and-swap).
     * <p>
     * Contract (implementations that share state between JVMs/nodes must honour it):
     * <ul>
     *     <li>returns {@code false} iff the stored version differs from {@code expectedVersion}
     *     (nothing is written in that case);</li>
     *     <li>on success the stored version becomes {@code expectedVersion + 1}
     *     ({@code next.version()} is ignored on input);</li>
     *     <li>a missing entry has version 0: {@code expectedVersion == 0} creates it, and of two
     *     concurrent creations exactly one succeeds, the other returns {@code false};</li>
     *     <li>a legacy entry stored before versions existed reads as version 0.</li>
     * </ul>
     * Callers re-load and retry on {@code false}.
     * <p>
     * The default implementation keeps the pre-1.2 behaviour for stores written by third
     * parties: an unconditional {@link #save(NRateLimitValueModel)} that always returns
     * {@code true}. Such stores are only correct when a single JVM uses them.
     *
     * @param next            the state to store
     * @param expectedVersion the version that was loaded and on which {@code next} is based
     * @return true if stored, false on a version conflict
     * @since 1.2.0
     */
    default boolean compareAndSave(NRateLimitValueModel next, long expectedVersion) {
        save(next);
        return true;
    }
}
