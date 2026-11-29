package net.thevpc.nuts.concurrent;

import net.thevpc.nuts.internal.rpi.NConcurrentRPI;

/**
 * Factory of {@link NAttemptGuard}s over an {@link NAttemptGuardStore}.
 * <pre>
 * NAttemptGuardFactory.of(new NAttemptGuardStoreJdbc(ds, "postgres#16", null, stringifier))
 *     .ofBuilder("2fa:42").maxFailures(5).build();
 * </pre>
 *
 * @since 1.2.0
 */
public interface NAttemptGuardFactory {
    /**
     * @return the current factory (the configured one, or the in-memory default)
     */
    static NAttemptGuardFactory of() {
        return NConcurrentRPI.of().getAttemptGuardFactory();
    }

    /**
     * @return the in-memory factory (node-local)
     */
    static NAttemptGuardFactory ofMem() {
        return NConcurrentRPI.of().getMemoryAttemptGuardFactory();
    }

    /**
     * @return the default factory
     */
    static NAttemptGuardFactory ofDefault() {
        return NConcurrentRPI.of().getDefaultAttemptGuardFactory();
    }

    /**
     * @param factory factory returned by {@link #of()} from now on (null restores the default)
     */
    static void configure(NAttemptGuardFactory factory) {
        NConcurrentRPI.of().setAttemptGuardFactory(factory);
    }

    /**
     * @param store store
     * @return a factory over the given store
     */
    static NAttemptGuardFactory of(NAttemptGuardStore store) {
        return NConcurrentRPI.of().getAttemptGuardFactory().withStore(store);
    }

    /**
     * @param id guard id
     * @return a builder
     */
    NAttemptGuardBuilder ofBuilder(String id);

    /**
     * @param store store
     * @return a factory over the given store (this one if unchanged)
     */
    NAttemptGuardFactory withStore(NAttemptGuardStore store);

    /**
     * @return the store
     */
    NAttemptGuardStore store();
}
