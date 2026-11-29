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

import java.util.function.Supplier;

/**
 * Node-local cached value, used for anonymous values (no explicit id, hence never shared):
 * the pre-1.2 behaviour, without any store access.
 * <p>
 * The evaluated state is an <b>immutable snapshot published through a volatile reference</b>; the fast path of
 * {@link #get()} reads that one reference and never takes a lock, the slow path (compute, invalidate, set)
 * replaces it under the monitor. Before, the same state lived in several plain fields written one by one:
 * a reader that ran during {@link #invalidate()} or during a recomputation could see the new "evaluated, no
 * error" flag together with the old (or cleared) value and return {@code null}, e.g. an unboxing
 * {@code NullPointerException} on a {@code NCachedValue<Boolean>} such as a repository's accessibility.
 * The configuration (expiry, retries) stays in the model: it is set once, before sharing.
 */
public final class NCachedValueLocalImpl<T> implements NCachedValue<T> {

    /**
     * one consistent view of the evaluation: replaced as a whole, never mutated
     */
    private static final class State {
        static final State EMPTY = new State(null, null, null, null, 0, 0, false);
        final Object value;
        final Object lastValidValue;
        final Object error;
        /**
         * null = never evaluated, FALSE = last evaluation succeeded, TRUE = failed
         */
        final Boolean errorState;
        final long lastEvalTimestamp;
        final int failedAttempts;
        final boolean invalidated;

        State(Object value, Object lastValidValue, Object error, Boolean errorState, long lastEvalTimestamp, int failedAttempts, boolean invalidated) {
            this.value = value;
            this.lastValidValue = lastValidValue;
            this.error = error;
            this.errorState = errorState;
            this.lastEvalTimestamp = lastEvalTimestamp;
            this.failedAttempts = failedAttempts;
            this.invalidated = invalidated;
        }
    }

    private final NCachedValueFactoryImpl factory;
    private final Supplier<T> supplier;
    private volatile NCachedValueModel model;
    private volatile State state = State.EMPTY;

    NCachedValueLocalImpl(String id, Supplier<T> supplier, NCachedValueFactoryImpl factory) {
        this.supplier = NAssert.requireNamedNonNull(supplier);
        this.factory = NAssert.requireNamedNonNull(factory);
        this.model = new NCachedValueModel(NAssert.requireNamedNonNull(id, "id"));
        reload();
    }

    public void reload() {
        synchronized (this) {
            NCachedValueModel m = new NCachedValueModel(model.id());
            m.expiry(NDuration.ofMillis(Long.MAX_VALUE));
            m.retryPeriod(NDuration.ZERO);
            // local: not stored
            model = m;
        }
    }

    @Override
    public NCachedValue<T> expiryMillis(long expiry) {
        return expiry(NDuration.ofMillis(expiry));
    }

    public NCachedValueLocalImpl<T> expiry(NDuration expiry) {
        model.expiry(NAssert.requireNamedNonNull(expiry));
        return this;
    }

    public NCachedValueLocalImpl<T> maxRetries(int maxRetries) {
        if (maxRetries < 0) throw new IllegalArgumentException("maxRetries >= 0");
        model.maxRetries(maxRetries);
        return this;
    }

    public NCachedValueLocalImpl<T> retryPeriod(NDuration retryPeriod) {
        model.retryPeriod(retryPeriod);
        return this;
    }

    public NCachedValueLocalImpl<T> retry(int maxRetries, NDuration retryPeriod) {
        return maxRetries(maxRetries).retryPeriod(retryPeriod);
    }

    public NCachedValueLocalImpl<T> retainLastOnFailure(boolean retain) {
        model.retainLastOnFailure(retain);
        return this;
    }

    public NCachedValue<T> invalidate() {
        synchronized (this) {
            State s = state;
            // a reader sees either the state before or this one, never "evaluated, valid, value cleared"
            state = new State(null, s.lastValidValue, s.error, Boolean.FALSE, s.lastEvalTimestamp, s.failedAttempts, true);
        }
        return this;
    }

    public boolean isValid() {
        State s = state;
        if (s.invalidated) {
            return false;
        }
        Boolean lastAttemptError = s.errorState;
        if (lastAttemptError != null && lastAttemptError) {
            return false;
        }
        NDuration expiry = model.expiry();
        if (expiry == null) {
            return true;
        }
        long now = System.currentTimeMillis();
        return now - s.lastEvalTimestamp <= expiry.toMillis(); // not expired
    }

    public boolean isError() {
        Boolean lastAttemptError = state.errorState;
        return lastAttemptError != null && lastAttemptError;
    }

    public boolean isEvaluated() {
        return state.errorState != null;
    }

    public boolean isExpired() {
        State s = state;
        if (s.invalidated) {
            return true;
        }
        NDuration expiry = model.expiry();
        if (expiry == null) {
            return false;
        }
        return System.currentTimeMillis() - s.lastEvalTimestamp >= expiry.toMillis();
    }

    private boolean expired(State s, long now) {
        NDuration expiry = model.expiry();
        return s.errorState == null || s.invalidated || (expiry != null && (now - s.lastEvalTimestamp >= expiry.toMillis()));
    }

    private boolean canRetry(State s, long now) {
        NDuration rp = model.retryPeriod();
        long effectiveRetryPeriod = rp != null ? rp.toMillis() : 0;
        return s.errorState == null
                || !s.errorState
                || (s.failedAttempts < model.maxRetries() && (now - s.lastEvalTimestamp >= effectiveRetryPeriod));
    }

    @SuppressWarnings("unchecked")
    private T failureResult(State s) {
        if (model.isRetainLastOnFailure() && s.lastValidValue != null) {
            return (T) s.lastValidValue;
        }
        throwAsRuntime(s.error);
        return null; // unreachable
    }

    @SuppressWarnings("unchecked")
    public T get() {
        // fast path: one volatile read, no lock
        State s = state;
        long now = System.currentTimeMillis();
        if (!expired(s, now) && (s.errorState == null || !s.errorState)) {
            return (T) s.value;
        }
        if (!canRetry(s, now)) {
            return failureResult(s);
        }
        synchronized (this) {
            s = state;
            now = System.currentTimeMillis();
            if (!expired(s, now) && s.errorState != null && !s.errorState) {
                return (T) s.value;
            }
            if (!canRetry(s, now)) {
                return failureResult(s);
            }
            return _computeAndSet0(now, supplier);
        }
    }

    /**
     * computes with {@code supplier} and publishes the outcome as ONE state; the caller holds the monitor
     */
    @SuppressWarnings("unchecked")
    private T _computeAndSet0(long now, Supplier<T> supplier) {
        State before = state;
        try {
            T value = supplier.get();
            state = new State(value, value, null, Boolean.FALSE, now, 0, false);
            return value;
        } catch (Throwable ex) {
            State failed = new State(null, before.lastValidValue, ex, Boolean.TRUE, now, Math.max(0, before.failedAttempts + 1), false);
            state = failed;
            if (model.isRetainLastOnFailure() && failed.lastValidValue != null) {
                return (T) failed.lastValidValue;
            }
            throwAsRuntime(ex);
            return null; // unreachable
        }
    }

    @Override
    public NCachedValue<T> update(Supplier<T> supplier) {
        long now = System.currentTimeMillis();
        synchronized (this) {
            _computeAndSet0(now, supplier == null ? this.supplier : supplier);
        }
        return this;
    }

    @Override
    public NCachedValue<T> update() {
        long now = System.currentTimeMillis();
        synchronized (this) {
            _computeAndSet0(now, supplier);
        }
        return this;
    }

    @Override
    public NCachedValue<T> value(T value) {
        long now = System.currentTimeMillis();
        synchronized (this) {
            state = new State(value, value, null, Boolean.FALSE, now, 0, false);
        }
        return this;
    }

    @Override
    public boolean computeAndSetIfInvalid(Supplier<T> supplier) {
        long now = System.currentTimeMillis();
        synchronized (this) {
            if (!isValid()) {
                _computeAndSet0(now, supplier == null ? this.supplier : supplier);
                return true;
            }
            return false;
        }
    }

    public boolean setValueIfInvalid(T value) {
        long now = System.currentTimeMillis();
        synchronized (this) {
            if (!isValid()) { // no valid value currently
                state = new State(value, value, null, Boolean.FALSE, now, 0, false);
                return true;
            }
            return false;
        }
    }

    private static void throwAsRuntime(Object ex) {
        if (ex instanceof Throwable) {
            throw NException.ofUncheckedException((Throwable) ex);
        }
        throw new NIllegalStateException(NMsg.ofC("unexpected exception : %s", ex));
    }

    @Override
    public NElement describe() {
        State s = state;
        NCachedValueModel m = model;
        NTupleElementBuilder b = NElement.ofTupleBuilder("CachedValue")
                .add("supplier", NDescribables.describeResolveOrSimplify(supplier));

        if (m.expiry() != null) {
            b.add("expiry", NDescribables.describeResolveOrSimplify(m.expiry().toMillis()));
        }
        if (m.retryPeriod() != null) {
            b.add("retryPeriod", NDescribables.describeResolveOrSimplify(m.retryPeriod().toMillis()));
        }
        b.add("maxRetries", NDescribables.describeResolveOrSimplify(m.maxRetries()));
        Boolean ev = s.errorState;
        b.add("evaluated", ev != null);
        if (ev != null) {
            b.add("success", !ev);
            if (!ev) {
                b.add("value", NDescribables.describeResolveOrSimplify(s.value));
            } else {
                b.add("error", NDescribables.describeResolveOrSimplify(s.error));
            }
        }
        return b
                .build();
    }
}
