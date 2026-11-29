package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NDescribables;
import net.thevpc.nuts.elem.NTupleElementBuilder;
import net.thevpc.nuts.reflect.NBeanContainer;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NAssert;
import net.thevpc.nuts.util.NIllegalStateException;

import java.util.function.Supplier;

/**
 * Once value with an explicit id, backed by the factory's store (since 1.2.0 cluster-safe):
 * <ul>
 *     <li>the computation is claimed through compare-and-save (execution lease), so across
 *     all nodes sharing the store the supplier runs once; other callers wait for the result
 *     (a crashed owner's claim is taken over when its lease expires);</li>
 *     <li>the result (or the failure) is persisted, so a restart does not recompute it;</li>
 *     <li>a failure is final, like a value: {@code get()} rethrows it (on another node, where the
 *     exception object is not available, as an {@link NIllegalStateException}).</li>
 * </ul>
 * Anonymous values (no id) use {@link NOnceValueLocalImpl} instead.
 */
public final class NOnceValueImpl<T> implements NOnceValue<T> {

    private final NOnceValueStore store;
    /**
     * local holder of the supplier + last known state; once evaluated it never changes
     */
    private volatile NOnceValueModel model;
    private final String me = NExecutionLease.newOwnerId();

    NOnceValueImpl(String id, Supplier<T> supplier, NOnceValueStore store) {
        NAssert.requireNamedNonNull(supplier, "supplier");
        this.store = store;
        this.model = new NOnceValueModel(NAssert.requireNamedNonNull(id, "id"), supplier);
        reload();
    }

    private <V> V inContainer(NCallable<V> c) {
        if (NBeanContainer.scopedStack() != null) {
            return NBeanContainer.scopedStack().callWith(NBeanContainer.current(), c);
        }
        return c.call();
    }

    private NOnceValueModel loadAttached() {
        NOnceValueModel m = inContainer(() -> store.load(model.id()));
        if (m != null) {
            m.supplier(model.supplier());
        }
        return m;
    }

    public void reload() {
        synchronized (this) {
            for (int attempt = 0; attempt < NConcurrentCas.DEFAULT_ATTEMPTS; attempt++) {
                NOnceValueModel m = loadAttached();
                if (m != null) {
                    model = m;
                    return;
                }
                // create only if absent: never overwrite another node's value
                NOnceValueModel fresh = new NOnceValueModel(model.id(), model.supplier());
                if (inContainer(() -> store.compareAndSave(fresh, 0))) {
                    model = fresh.version(1);
                    return;
                }
                NConcurrentCas.backoff(attempt);
            }
        }
    }

    private static boolean evaluated(NOnceValueModel m) {
        return m.errorState() != null;
    }

    private T valueOf(NOnceValueModel m) {
        if (Boolean.TRUE.equals(m.errorState())) {
            Throwable e = m.error();
            if (e == null) {
                throw new NIllegalStateException(NMsg.ofC("once value %s failed (on another node or before a restart)", m.id()));
            }
            sneakyThrow(e);
        }
        return (T) m.value();
    }

    @Override
    public T get() {
        NOnceValueModel local = model;
        if (evaluated(local)) {
            return valueOf(local);
        }
        return evaluate((Supplier<T>) local.supplier()).value;
    }

    private static final class Evaluated<T> {
        final T value;
        final boolean here;

        Evaluated(T value, boolean here) {
            this.value = value;
            this.here = here;
        }
    }

    /**
     * claims the computation (or waits for the owner), computes with {@code supplier}, publishes
     */
    private Evaluated<T> evaluate(Supplier<T> supplier) {
        synchronized (this) {
            while (true) {
                NOnceValueModel m = loadAttached();
                if (m == null) {
                    reload();
                    continue;
                }
                if (evaluated(m)) {
                    model = m;
                    return new Evaluated<>(valueOf(m), false);
                }
                long now = System.currentTimeMillis();
                if (NExecutionLease.heldByOther(m.owner(), m.leaseUntil(), me, now)) {
                    NExecutionLease.pause(); // another node is computing it
                    continue;
                }
                m.owner(me).leaseUntil(now + NExecutionLease.DEFAULT_LEASE_MS);
                if (!inContainer(() -> store.compareAndSave(m, m.version()))) {
                    continue;
                }
                m.version(m.version() + 1);
                // we own the computation
                T value;
                Throwable error = null;
                try {
                    value = supplier.get();
                } catch (Throwable ex) {
                    value = null;
                    error = ex;
                }
                NOnceValueModel published = publish(m, value, error);
                model = published;
                if (published.owner() == null && error != null && published.error() == error) {
                    sneakyThrow(error);
                }
                return new Evaluated<>(valueOf(published), true);
            }
        }
    }

    private NOnceValueModel publish(NOnceValueModel claimed, T value, Throwable error) {
        NOnceValueModel m = claimed;
        while (true) {
            if (evaluated(m)) {
                // our lease expired and another node published first: its value wins
                return m;
            }
            m.value(value).error(error).errorState(error != null).owner(null).leaseUntil(0);
            NOnceValueModel toStore = m;
            if (inContainer(() -> store.compareAndSave(toStore, toStore.version()))) {
                return m.version(m.version() + 1);
            }
            m = loadAttached();
            if (m == null) {
                // deleted (closed) meanwhile: keep the value locally
                return new NOnceValueModel(claimed.id(), claimed.supplier()).value(value).error(error).errorState(error != null);
            }
        }
    }

    /**
     * Sets the value with {@code supplier} if it has not been evaluated yet (here or on another
     * node).
     *
     * @return true if this call set it
     */
    @Override
    public boolean trySupply(Supplier<T> supplier) {
        if (evaluated(model)) {
            return false;
        }
        try {
            return evaluate(supplier).here;
        } catch (RuntimeException | Error e) {
            return true; // this call evaluated it, to a failure
        }
    }

    @Override
    public T orElseSet(Supplier<T> value) {
        trySupply(value);
        return get();
    }

    /**
     * @return the value when evaluated successfully, {@code value} when the evaluation failed
     */
    @Override
    public T orElse(T value) {
        try {
            return get();
        } catch (RuntimeException e) {
            return value;
        }
    }

    public boolean trySet(T value) {
        return trySupply(() -> value);
    }

    private NOnceValueModel current() {
        NOnceValueModel local = model;
        if (evaluated(local)) {
            return local;
        }
        NOnceValueModel m = loadAttached();
        if (m != null) {
            model = m;
            return m;
        }
        return local;
    }

    @Override
    public boolean isValid() {
        Boolean errorState = current().errorState();
        return errorState != null && !errorState;
    }

    @Override
    public boolean isError() {
        Boolean errorState = current().errorState();
        return errorState != null && errorState;
    }

    public boolean isEvaluated() {
        return evaluated(current());
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneakyThrow(Throwable e) throws E {
        throw (E) e;
    }

    @Override
    public NElement describe() {
        NOnceValueModel m = current();
        Boolean errorState = m.errorState();
        NTupleElementBuilder u = NElement.ofTupleBuilder("OnceValue")
                .add("id", m.id())
                .add("evaluated", errorState != null);
        if (errorState != null) {
            u.add("success", !errorState);
            if (errorState) {
                u.add("error", NDescribables.describeResolveOrSimplify(m.error()));
            } else {
                u.add("value", NDescribables.describeResolveOrSimplify(m.value()));
            }
        }
        return u.build();
    }

    @Override
    public String toString() {
        NOnceValueModel m = current();
        Boolean errorState = m.errorState();
        if (errorState != null) {
            if (!errorState) {
                return String.valueOf(m.value());
            } else {
                return "error:" + m.error();
            }
        } else {
            return "<pending...>";
        }
    }

    @Override
    public void close() {
        synchronized (store) {
            store.delete(model.id());
        }
    }
}
