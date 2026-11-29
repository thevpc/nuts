package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NCachedValue;
import net.thevpc.nuts.concurrent.NCachedValueModel;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NDescribables;
import net.thevpc.nuts.elem.NTupleElementBuilder;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.NAssert;
import net.thevpc.nuts.util.NException;
import net.thevpc.nuts.util.NIllegalStateException;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Cached value with an explicit id, backed by the factory's store (since 1.2.0 cluster-safe):
 * every read sees the shared state (so a refresh made by one node is visible to all), a
 * refresh is claimed through compare-and-save (execution lease) so one node recomputes while
 * the others wait for its result, and every write is a compare-and-save.
 * Anonymous values (no id) use {@link NCachedValueLocalImpl} instead.
 */
public final class NCachedValueImpl<T> implements NCachedValue<T> {
    private static final int UPDATE_MAX_ATTEMPTS = 200;
    private final NCachedValueFactoryImpl factory;
    private final Supplier<T> supplier;
    private final String id;
    private final String me = NExecutionLease.newOwnerId();
    /**
     * last known state (for describe/toString only)
     */
    private volatile NCachedValueModel model;

    NCachedValueImpl(String id, Supplier<T> supplier, NCachedValueFactoryImpl factory) {
        this.supplier = NAssert.requireNamedNonNull(supplier);
        this.factory = NAssert.requireNamedNonNull(factory);
        this.id = NAssert.requireNamedNonNull(id, "id");
        this.model = new NCachedValueModel(id);
        reload();
    }

    private NCachedValueModel load() {
        NCachedValueModel m = factory.store().load(id);
        if (m == null) {
            reload();
            m = factory.store().load(id);
        }
        if (m != null) {
            model = m;
        }
        return m == null ? model : m;
    }

    private boolean cas(NCachedValueModel m) {
        if (factory.store().compareAndSave(m, m.version())) {
            m.version(m.version() + 1);
            model = m;
            return true;
        }
        return false;
    }

    public void reload() {
        synchronized (this) {
            for (int attempt = 0; attempt < NConcurrentCas.DEFAULT_ATTEMPTS; attempt++) {
                NCachedValueModel m = factory.store().load(id);
                if (m != null) {
                    model = m;
                    return;
                }
                // create only if absent: never overwrite another node's value
                NCachedValueModel fresh = new NCachedValueModel(id);
                fresh.expiry(NDuration.ofMillis(Long.MAX_VALUE));
                fresh.retryPeriod(NDuration.ZERO);
                if (factory.store().compareAndSave(fresh, 0)) {
                    model = fresh.version(1);
                    return;
                }
                NConcurrentCas.backoff(attempt);
            }
        }
    }

    /**
     * CAS loop applying {@code change} to the fresh state
     */
    private NCachedValueModel mutate(Consumer<NCachedValueModel> change) {
        for (int attempt = 0; attempt < UPDATE_MAX_ATTEMPTS; attempt++) {
            NCachedValueModel m = load();
            change.accept(m);
            if (cas(m)) {
                return m;
            }
            NConcurrentCas.backoff(Math.min(attempt, 5));
        }
        throw new NIllegalStateException(NMsg.ofC("cached value %s: could not commit to the store after %s attempts (concurrent updates)", id, UPDATE_MAX_ATTEMPTS));
    }

    @Override
    public NCachedValue<T> expiryMillis(long expiry) {
        return expiry(NDuration.ofMillis(expiry));
    }

    public NCachedValueImpl<T> expiry(NDuration expiry) {
        NAssert.requireNamedNonNull(expiry);
        mutate(m -> m.expiry(expiry));
        return this;
    }

    public NCachedValueImpl<T> maxRetries(int maxRetries) {
        if (maxRetries < 0) throw new IllegalArgumentException("maxRetries >= 0");
        mutate(m -> m.maxRetries(maxRetries));
        return this;
    }

    public NCachedValueImpl<T> retryPeriod(NDuration retryPeriod) {
        mutate(m -> m.retryPeriod(retryPeriod));
        return this;
    }

    public NCachedValueImpl<T> retry(int maxRetries, NDuration retryPeriod) {
        return maxRetries(maxRetries).retryPeriod(retryPeriod);
    }

    public NCachedValueImpl<T> retainLastOnFailure(boolean retain) {
        mutate(m -> m.retainLastOnFailure(retain));
        return this;
    }

    public NCachedValue<T> invalidate() {
        mutate(m -> {
            m.errorState(false);
            m.value(null);
            m.invalidated(true);
        });
        return this;
    }

    private static boolean isValid(NCachedValueModel m, long now) {
        if (m.isInvalidated()) {
            return false;
        }
        Boolean lastAttemptError = m.errorState();
        if (lastAttemptError == null || lastAttemptError) {
            return false;
        }
        if (m.expiry() == null) {
            return true;
        }
        return now - m.lastEvalTimestamp() < m.expiry().toMillis(); // not expired
    }

    public boolean isValid() {
        return isValid(load(), System.currentTimeMillis());
    }

    public boolean isError() {
        Boolean lastAttemptError = load().errorState();
        return lastAttemptError != null && lastAttemptError;
    }

    public boolean isEvaluated() {
        return load().errorState() != null;
    }

    public boolean isExpired() {
        NCachedValueModel m = load();
        if (m.isInvalidated()) {
            return true;
        }
        if (m.expiry() == null) {
            return false;
        }
        return System.currentTimeMillis() - m.lastEvalTimestamp() >= m.expiry().toMillis();
    }

    private T failureResult(NCachedValueModel m) {
        if (m.isRetainLastOnFailure() && m.lastValidValue() != null) {
            return (T) m.lastValidValue();
        }
        Throwable e = m.error();
        if (e == null) {
            throw new NIllegalStateException(NMsg.ofC("cached value %s: last evaluation failed (on another node or before a restart)", id));
        }
        throw NException.ofUncheckedException(e);
    }

    public T get() {
        synchronized (this) {
            while (true) {
                NCachedValueModel m = load();
                long now = System.currentTimeMillis();
                if (isValid(m, now)) {
                    return (T) m.value();
                }
                Boolean evb = m.errorState();
                long effectiveRetryPeriod = (m.retryPeriod() != null ? m.retryPeriod().toMillis() : 0);
                boolean canRetry = evb == null
                        || !evb
                        || m.isInvalidated()
                        || (m.failedAttempts() < m.maxRetries() && (now - m.lastEvalTimestamp() >= effectiveRetryPeriod));
                if (!canRetry) {
                    return failureResult(m);
                }
                if (NExecutionLease.heldByOther(m.owner(), m.leaseUntil(), me, now)) {
                    NExecutionLease.pause(); // another node is refreshing it
                    continue;
                }
                return refresh(m, supplier, now);
            }
        }
    }

    /**
     * claims the refresh on the loaded state {@code m}, computes, publishes; when the claim is
     * lost, re-reads (the caller loop decides again)
     */
    private T refresh(NCachedValueModel m, Supplier<T> s, long now) {
        m.owner(me).leaseUntil(now + NExecutionLease.DEFAULT_LEASE_MS);
        if (!cas(m)) {
            return get();
        }
        T value = null;
        Throwable error = null;
        try {
            value = s.get();
        } catch (Throwable ex) {
            error = ex;
        }
        final T fv = value;
        final Throwable fe = error;
        NCachedValueModel published = mutate(x -> {
            x.invalidated(false);
            x.lastEvalTimestamp(now);
            x.owner(null).leaseUntil(0);
            if (fe == null) {
                x.lastValidValue(fv);
                x.failedAttempts(0);
                x.value(fv);
                x.error(null);
                x.errorState(false);
            } else {
                x.failedAttempts(Math.max(0, x.failedAttempts() + 1));
                x.value(null);
                x.error(fe);
                x.errorState(true);
            }
        });
        if (fe != null) {
            return failureResult(published);
        }
        return fv;
    }

    @Override
    public NCachedValue<T> update(Supplier<T> supplier) {
        synchronized (this) {
            Supplier<T> s = supplier == null ? this.supplier : supplier;
            while (true) {
                NCachedValueModel m = load();
                long now = System.currentTimeMillis();
                if (NExecutionLease.heldByOther(m.owner(), m.leaseUntil(), me, now)) {
                    NExecutionLease.pause();
                    continue;
                }
                try {
                    refresh(m, s, now);
                } catch (RuntimeException e) {
                    // the failure is recorded in the state, like the pre-1.2 behaviour
                    if (!m.isRetainLastOnFailure()) {
                        throw e;
                    }
                }
                return this;
            }
        }
    }

    @Override
    public NCachedValue<T> update() {
        return update(null);
    }

    @Override
    public NCachedValue<T> value(T value) {
        long now = System.currentTimeMillis();
        mutate(m -> {
            m.lastValidValue(value);
            m.lastEvalTimestamp(now);
            m.failedAttempts(0);
            m.value(value);
            m.error(null);
            m.errorState(false);
            m.invalidated(false);
        });
        return this;
    }

    @Override
    public boolean computeAndSetIfInvalid(Supplier<T> supplier) {
        synchronized (this) {
            NCachedValueModel m = load();
            long now = System.currentTimeMillis();
            if (isValid(m, now)) {
                return false;
            }
            refresh(m, supplier == null ? this.supplier : supplier, now);
            return true;
        }
    }

    public boolean setValueIfInvalid(T value) {
        long now = System.currentTimeMillis();
        boolean[] set = new boolean[1];
        mutate(m -> {
            set[0] = false;
            if (!isValid(m, now)) {
                m.lastValidValue(value);
                m.lastEvalTimestamp(now);
                m.failedAttempts(0);
                m.value(value);
                m.error(null);
                m.errorState(false);
                m.invalidated(false);
                set[0] = true;
            }
        });
        return set[0];
    }

    @Override
    public NElement describe() {
        NCachedValueModel m = model;
        NTupleElementBuilder b = NElement.ofTupleBuilder("CachedValue")
                .add("id", id)
                .add("supplier", NDescribables.describeResolveOrSimplify(supplier));
        if (m.expiry() != null) {
            b.add("expiry", NDescribables.describeResolveOrSimplify(m.expiry().toMillis()));
        }
        if (m.retryPeriod() != null) {
            b.add("retryPeriod", NDescribables.describeResolveOrSimplify(m.retryPeriod().toMillis()));
        }
        b.add("maxRetries", NDescribables.describeResolveOrSimplify(m.maxRetries()));
        Boolean ev = m.errorState();
        b.add("evaluated", ev != null);
        if (ev != null) {
            b.add("success", !ev);
            if (!ev) {
                b.add("value", NDescribables.describeResolveOrSimplify(m.value()));
            } else {
                b.add("error", NDescribables.describeResolveOrSimplify(m.error()));
            }
        }
        return b.build();
    }
}
