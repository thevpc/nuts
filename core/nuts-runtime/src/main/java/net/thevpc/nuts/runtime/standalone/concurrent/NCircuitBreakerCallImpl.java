package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.reflect.NBeanContainer;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.NAssert;
import net.thevpc.nuts.concurrent.NCallable;
import net.thevpc.nuts.util.NException;

import java.util.function.Consumer;
import java.util.function.IntFunction;

/**
 * Circuit breaker whose state (status, counters, open timestamp, last valid result) lives in
 * the store. Since 1.2.0 every decision reads the stored state and every transition is a
 * compare-and-save, so all nodes sharing the store see the same circuit and every failure is
 * counted. Lambdas (caller, retry periods) are node-local and re-attached after each load.
 */
public class NCircuitBreakerCallImpl<T> implements NCircuitBreakerCall<T> {
    /**
     * cap of attempts when recording an outcome (contention is per id and short)
     */
    private static final int RECORD_MAX_ATTEMPTS = 200;
    private NBeanContainer beanContainer;
    private final NCircuitBreakerCallStore store;
    /**
     * local configuration holder (lambdas) + last known state
     */
    private volatile NCircuitBreakerCallModel model;

    public NCircuitBreakerCallImpl(String id, NCallable<T> callable, NBeanContainer beanContainer, NCircuitBreakerCallStore store) {
        this.beanContainer = beanContainer;
        this.store = store;
        this.model = new NCircuitBreakerCallModel(id);
        this.model.caller(callable);
        reload();
    }

    private <V> V inContainer(NCallable<V> c) {
        if (beanContainer != null && NBeanContainer.scopedStack() != null) {
            return NBeanContainer.scopedStack().callWith(beanContainer, c);
        }
        return c.call();
    }

    private NCircuitBreakerCallModel loadAttached() {
        NCircuitBreakerCallModel m = inContainer(() -> store.load(model.id()));
        if (m != null) {
            m.caller(model.caller());
            m.successRetryPeriod(model.successRetryPeriod());
            m.failureRetryPeriod(model.failureRetryPeriod());
        }
        return m;
    }

    private boolean cas(NCircuitBreakerCallModel m) {
        return inContainer(() -> store.compareAndSave(m, m.version()));
    }

    public void reload() {
        synchronized (this) {
            NAssert.requireNamedNonNull(model.caller(), "caller");
            for (int attempt = 0; attempt < NConcurrentCas.DEFAULT_ATTEMPTS; attempt++) {
                NCircuitBreakerCallModel m = loadAttached();
                if (m != null) {
                    model = m;
                    return;
                }
                // create only if absent: never overwrite another node's state
                NCircuitBreakerCallModel fresh = model;
                if (inContainer(() -> store.compareAndSave(fresh, 0))) {
                    model.version(1);
                    return;
                }
                NConcurrentCas.backoff(attempt);
            }
        }
    }

    /**
     * CAS loop: applies {@code change} to the freshly loaded state and stores it.
     *
     * @return the stored state, or the last loaded one when the cap was reached
     */
    private NCircuitBreakerCallModel update(Consumer<NCircuitBreakerCallModel> change) {
        NCircuitBreakerCallModel m = null;
        for (int attempt = 0; attempt < RECORD_MAX_ATTEMPTS; attempt++) {
            m = loadAttached();
            if (m == null) {
                reload();
                continue;
            }
            change.accept(m);
            if (cas(m)) {
                m.version(m.version() + 1);
                model = m;
                return m;
            }
            NConcurrentCas.backoff(Math.min(attempt, 5));
        }
        return m;
    }

    @Override
    public NCircuitBreakerCall<T> failureThreshold(int failureThreshold) {
        synchronized (this) {
            model.failureThreshold(failureThreshold);
            update(m -> m.failureThreshold(failureThreshold));
        }
        return this;
    }

    @Override
    public NCircuitBreakerCall<T> successThreshold(int successThreshold) {
        synchronized (this) {
            model.successThreshold(successThreshold);
            update(m -> m.successThreshold(successThreshold));
        }
        return this;
    }

    // retry periods are lambdas: node-local configuration, not persisted

    @Override
    public NCircuitBreakerCall<T> successRetryPeriod(IntFunction<NDuration> retryPeriod) {
        synchronized (this) {
            model.successRetryPeriod(retryPeriod);
        }
        return this;
    }

    @Override
    public NCircuitBreakerCall<T> failureRetryPeriod(IntFunction<NDuration> retryPeriod) {
        synchronized (this) {
            model.failureRetryPeriod(retryPeriod);
        }
        return this;
    }

    @Override
    public T callOrElse(NCallable<T> recover) {
        try {
            return call();
        } catch (Exception ex) {
            if (recover != null) {
                return recover.call();
            }
            return null;
        }
    }

    @Override
    public T call() {
        return call(false);
    }

    @Override
    public T callOrLast() {
        return call(true);
    }

    private static long openDelay(NCircuitBreakerCallModel m) {
        return m.failureRetryPeriod() != null
                ? m.failureRetryPeriod().apply(m.failureCount()).toMillis()
                : 5000; // fallback default
    }

    public T call(boolean useFallback) {
        // No monitor here: the protected call itself must run concurrently (a breaker guards a
        // dependency, it is not a mutex), and the admission/outcome writes are compare-and-save,
        // so they need no node-local exclusion to be correct.
        {
            // 1. admission, decided on the shared state
            NCircuitBreakerCallModel m;
            while (true) {
                m = loadAttached();
                if (m == null) {
                    reload();
                    continue;
                }
                long now = System.currentTimeMillis();
                if (m.status() == Status.OPEN) {
                    long openDelay = openDelay(m);
                    if (now - m.openTimestamp() >= openDelay) {
                        m.status(Status.HALF_OPEN);
                        m.successCount(0);
                        if (!cas(m)) {
                            continue; // another node moved first: decide again
                        }
                        m.version(m.version() + 1);
                    } else if (useFallback && m.lastValidResult() != null) {
                        model = m;
                        return (T) m.lastValidResult();
                    } else {
                        model = m;
                        throw new IllegalStateException("Circuit is OPEN, wait " + (openDelay - (now - m.openTimestamp())) + "ms");
                    }
                } else if (m.status() == Status.HALF_OPEN) {
                    long successDelay = m.successRetryPeriod() != null
                            ? m.successRetryPeriod().apply(m.successCount()).toMillis()
                            : 0;
                    if (successDelay > 0) {
                        try {
                            Thread.sleep(successDelay); // synchronous wait
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw NException.ofUncheckedException(e);
                        }
                    }
                }
                break;
            }
            model = m;
            // 2. the call itself, then 3. the outcome recorded through CAS
            T result;
            try {
                result = (T) m.caller().call();
            } catch (Exception ex) {
                NCircuitBreakerCallModel after = update(x -> onFailure(x, ex));
                if (useFallback && after != null && after.lastValidResult() != null) {
                    return (T) after.lastValidResult();
                }
                throw ex;
            }
            update(x -> onSuccess(x, result));
            return result;
        }
    }

    private static void onSuccess(NCircuitBreakerCallModel model, Object result) {
        switch (model.status()) {
            case HALF_OPEN:
                model.successCount(model.successCount() + 1);
                if (model.successCount() >= model.successThreshold()) {
                    model.status(Status.CLOSED);
                    model.failureCount(0);
                }
                break;
            case CLOSED:
                model.failureCount(0); // reset on success
                break;
        }
        model.lastValidResult(result);
    }

    private static void onFailure(NCircuitBreakerCallModel model, Throwable ex) {
        model.error(ex);
        switch (model.status()) {
            case HALF_OPEN:
            case CLOSED:
                model.failureCount(model.failureCount() + 1);
                if (model.failureCount() >= model.failureThreshold()) {
                    model.status(Status.OPEN);
                    model.openTimestamp(System.currentTimeMillis());
                }
                break;
            case OPEN:
                // already open (another node opened it meanwhile), do nothing
                break;
        }
    }

    @Override
    public void close() {
        synchronized (store) {
            store.delete(model.id());
        }
    }
}
