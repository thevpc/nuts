package net.thevpc.nuts.concurrent;

import net.thevpc.nuts.elem.NDescribable;

/**
 * Lockout with exponential backoff after N consecutive failures: a brute-force guard for
 * logins, 2FA codes, PINs... (the Keycloak "temporary lockout" / ASP.NET Identity lockout
 * model).
 * <p>
 * Semantics:
 * <ul>
 *     <li>the guard locks as soon as {@code failures >= maxFailures};</li>
 *     <li>the n-th lock lasts {@code min(baseLock * multiplier^(n-1), maxLock)};</li>
 *     <li><b>failures recorded while locked are ignored</b>: they neither extend nor escalate
 *     the lock and are not counted, so hammering cannot keep a victim locked forever (the
 *     caller should refuse the attempt anyway: call {@link #check()} first);</li>
 *     <li>when a lock expires the failure count restarts at 0 and the level is kept, so the
 *     next {@code maxFailures} failures lock again, for longer;</li>
 *     <li>{@link #recordSuccess()} and {@link #reset()} clear failures and level;</li>
 *     <li>with a failure window, a period of that length without failures clears failures
 *     and level as well.</li>
 * </ul>
 * State lives in the factory's {@link NAttemptGuardStore}; with a shared (e.g. JDBC) store
 * the guard holds across nodes and restarts. Every mutation is an optimistic
 * compare-and-save, and a failure is never silently dropped: when the store stays contended
 * the call reports the guard as locked (fail closed).
 * <p>
 * Typical use:
 * <pre>
 * NAttemptGuard g = NAttemptGuardFactory.of().ofBuilder("2fa:" + userId)
 *         .maxFailures(5).baseLock(NDuration.ofSeconds(30)).maxLock(NDuration.ofMinutes(30))
 *         .build();
 * if (g.check().locked()) { refuse(g.check().retryAfter()); }
 * else if (codeOk) { g.recordSuccess(); } else { g.recordFailure(); }
 * </pre>
 *
 * @since 1.2.0
 */
public interface NAttemptGuard extends NDescribable, AutoCloseable {

    /**
     * @param id guard id
     * @return a builder on the default factory
     */
    static NAttemptGuardBuilder ofBuilder(String id) {
        return NAttemptGuardFactory.of().ofBuilder(id);
    }

    /**
     * @return guard id
     */
    String id();

    /**
     * Read-only view of the current state.
     *
     * @return current state
     */
    NAttemptGuardState check();

    /**
     * Records a failed attempt (ignored while locked).
     *
     * @return the state after the failure
     */
    NAttemptGuardState recordFailure();

    /**
     * Records a successful attempt: clears failures and level.
     *
     * @return the state after the success
     */
    NAttemptGuardState recordSuccess();

    /**
     * Clears failures, level and any lock.
     */
    void reset();

    /**
     * Releases local resources. Does <b>not</b> delete the persistent state (other nodes and
     * later instances keep seeing it); use {@link #reset()} to clear it.
     */
    @Override
    void close();
}
