package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.NCancelException;
import net.thevpc.nuts.util.NException;
import net.thevpc.nuts.util.NIllegalStateException;
import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.util.NAssert;
import net.thevpc.nuts.concurrent.NCallable;
import net.thevpc.nuts.text.NMsg;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * Retry call whose state (status, attempts, result) lives in the store.
 * <p>
 * Since 1.2.0 an execution is claimed through compare-and-save (execution lease: owner +
 * deadline), so two nodes never run the same call at the same time; a node that crashed
 * mid-call leaves a lease that another node takes over after it expires, continuing from the
 * persisted attempt count. Lambdas (caller, recover, handler, retry period) are not
 * persisted: they are re-attached from this instance after every load.
 */
public class NRetryCallImpl<T> implements NRetryCall<T> {
    private final NRetryCallStore store;
    /**
     * local configuration holder (lambdas) + last known state
     */
    private NRetryCallModel model;
    private final String me = NExecutionLease.newOwnerId();

    /**
     * the execution lease was taken over by another node: stop, do not count it as an attempt
     */
    static final class LostOwnershipException extends NIllegalStateException {
        LostOwnershipException(NMsg message) {
            super(message);
        }
    }

    public NRetryCallImpl(String id, NCallable<T> callable, NRetryCallStore store) {
        this.store = store;
        this.model = new NRetryCallModel(id);
        this.model.caller(callable);
        reload();
    }

    /**
     * the stored state with this instance's lambdas, or null when absent
     */
    private NRetryCallModel loadAttached() {
        NRetryCallModel m = store.load(model.id());
        if (m != null) {
            m.caller(model.caller());
            m.recover(model.recover());
            m.handler(model.handler());
            m.retryPeriod(model.retryPeriod());
        }
        return m;
    }

    public void reload() {
        synchronized (store) {
            NAssert.requireNamedNonNull(model.caller(), "caller");
            for (int attempt = 0; attempt < NConcurrentCas.DEFAULT_ATTEMPTS; attempt++) {
                NRetryCallModel m = loadAttached();
                if (m != null) {
                    model = m;
                    return;
                }
                // create only if absent: never overwrite another node's state
                if (store.compareAndSave(model, 0)) {
                    model.version(1);
                    return;
                }
                NConcurrentCas.backoff(attempt);
            }
        }
    }

    @Override
    public NRetryCall<T> maxRetries(int maxRetries) {
        int mr = Math.max(1, maxRetries);
        synchronized (store) {
            model.maxRetries(mr);
            for (int attempt = 0; attempt < NConcurrentCas.DEFAULT_ATTEMPTS * 10; attempt++) {
                NRetryCallModel m = loadAttached();
                if (m == null) {
                    reload();
                    continue;
                }
                if (m.maxRetries() == mr) {
                    model = m;
                    break;
                }
                m.maxRetries(mr);
                if (store.compareAndSave(m, m.version())) {
                    model = m.version(m.version() + 1);
                    break;
                }
                NConcurrentCas.backoff(Math.min(attempt, 5));
            }
        }
        return this;
    }

    @Override
    public NRetryCall<T> retryPeriod(NDuration period) {
        return retryPeriod(NRetryPeriodFunction.ofFixedPeriod(period));
    }

    // lambdas are node-local configuration: kept on this instance, not persisted

    @Override
    public NRetryCall<T> retryPeriod(NRetryPeriodFunction retryPeriod) {
        synchronized (store) {
            model.retryPeriod(retryPeriod);
        }
        return this;
    }

    @Override
    public NRetryCall<T> recover(NCallable<T> recover) {
        synchronized (store) {
            model.recover(recover);
        }
        return this;
    }

    @Override
    public NRetryCall<T> handler(NRetryHandler<T> handler) {
        synchronized (store) {
            model.handler(handler);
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
    public void close() {
        synchronized (store) {
            store.delete(model.id());
        }
    }

    /**
     * writes the owned state; false means the lease was lost (taken over by another node)
     */
    private void persist() {
        model.owner(me).leaseUntil(System.currentTimeMillis() + NExecutionLease.DEFAULT_LEASE_MS);
        if (store.compareAndSave(model, model.version())) {
            model.version(model.version() + 1);
        } else {
            throw new LostOwnershipException(NMsg.ofC("Call [%s]: lost ownership (lease expired and taken over by another node)", model.id()));
        }
    }

    /**
     * final write: releases the lease
     */
    private void persistAndRelease() {
        model.owner(null).leaseUntil(0);
        if (store.compareAndSave(model, model.version())) {
            model.version(model.version() + 1);
        } else {
            throw new LostOwnershipException(NMsg.ofC("Call [%s]: lost ownership (lease expired and taken over by another node)", model.id()));
        }
    }

    @Override
    public T call() {
        synchronized (this) {
            String id = model.id();
            // 1. claim the execution (atomic across nodes)
            for (int attempt = 0; ; attempt++) {
                NRetryCallModel m = loadAttached();
                if (m == null) {
                    reload();
                    continue;
                }
                model = m;
                long now = System.currentTimeMillis();
                // if already fully completed, return the result immediately
                if (m.status() == Status.HANDLED || m.status() == Status.SUCCEEDED) {
                    return (T) m.result();
                }
                if (m.status() == Status.CANCELLED) {
                    throw new NCancelException(NMsg.ofC("Call %s cancelled", id));
                }
                // prevent parallel execution (here or on another node)
                if (NExecutionLease.heldByOther(m.owner(), m.leaseUntil(), me, now)
                        || ((m.status() == Status.RUNNING || m.status() == Status.HANDLING) && m.owner() == null)) {
                    throw new NIllegalStateException(NMsg.ofC("Call [%s] is already running or handling.", id));
                }
                if (m.status() == Status.FAILED || m.status() == Status.HANDLER_FAILED) {
                    throw new NIllegalStateException(NMsg.ofC("Call [%s] already ended in state %s after %s attempts", id, m.status(), m.failedAttempts()));
                }
                m.status(Status.RUNNING).owner(me).leaseUntil(now + NExecutionLease.DEFAULT_LEASE_MS);
                if (store.compareAndSave(m, m.version())) {
                    m.version(m.version() + 1);
                    break;
                }
                if (attempt + 1 >= NConcurrentCas.DEFAULT_ATTEMPTS) {
                    throw new NIllegalStateException(NMsg.ofC("Call [%s]: could not claim the execution (concurrent updates)", id));
                }
                NConcurrentCas.backoff(attempt);
            }
            // 2. execute; every state write is owner-checked through CAS
            int maxRetries = Math.max(1, model.maxRetries());
            int attempts = model.failedAttempts();
            while (attempts < maxRetries) {
                try {
                    T result = (T) model.caller().call();
                    model.result(result);
                    model.status(Status.SUCCEEDED);
                    persist();
                    return handleResultAndFinish(result);
                } catch (Exception ex) {
                    if (ex instanceof LostOwnershipException) {
                        throw ex;
                    }
                    attempts++;
                    model.failedAttempts(attempts);
                    model.error(ex);
                    model.status(Status.FAILED_ATTEMPT);
                    persist();
                    if (attempts >= maxRetries) {
                        // final failure
                        model.status(Status.FAILED);
                        persist();
                        NCallable<T> recover = (NCallable<T>) model.recover();
                        if (recover != null) {
                            try {
                                T recovered = recover.call();
                                model.result(recovered);
                                model.status(Status.SUCCEEDED);
                                persist();
                                return handleResultAndFinish(recovered);
                            } catch (Exception rex) {
                                model.error(rex);
                                persistAndRelease();
                                throw rex;
                            }
                        } else {
                            persistAndRelease();
                            throw ex;
                        }
                    } else {
                        NDuration wait = model.retryPeriod() != null
                                ? model.retryPeriod().apply(attempts)
                                : NDuration.ZERO;
                        if (!wait.isZero()) {
                            model.status(Status.RETRYING);
                            persist();
                            try {
                                Thread.sleep(wait.toMillis());
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                throw NException.ofUncheckedException(ie);
                            }
                        }
                        model.status(Status.RUNNING);
                    }
                }
            }
            throw new NIllegalStateException(NMsg.ofC("Call [%s] ended in unexpected state: %s", id, model.status()));
        }
    }

    private T handleResultAndFinish(T result) {
        NRetryHandler<T> handler = (NRetryHandler<T>) model.handler();
        if (handler != null) {
            try {
                model.status(Status.HANDLING);
                persist();
                handler.handle(newCallResult());
                model.status(Status.HANDLED);
                persistAndRelease();
            } catch (Exception hx) {
                model.error(hx);
                model.status(Status.HANDLER_FAILED);
                persistAndRelease();
                throw hx;
            }
        } else {
            // no handler → mark as handled anyway
            model.status(Status.HANDLED);
            persistAndRelease();
        }
        return result;
    }

    private NRetryResult<T> newCallResult() {
        T result = (T) model.result();
        Status status = model.status();
        return new NRetryResult<T>() {
            @Override
            public String id() {
                return model.id();
            }

            @Override
            public NRetryCall<T> value() {
                return NRetryCallImpl.this;
            }

            @Override
            public boolean isValid() {
                return status == Status.SUCCEEDED;
            }

            @Override
            public boolean isError() {
                return status == Status.FAILED;
            }

            @Override
            public T result() {
                switch (status) {
                    case SUCCEEDED: {
                        return result;
                    }
                    case FAILED: {
                        throw NException.ofUncheckedException((Throwable) model.error());
                    }
                    case RUNNING: {
                        throw new NIllegalStateException(NMsg.ofC("still running"));
                    }
                    case QUEUED: {
                        throw new NIllegalStateException(NMsg.ofC("still queued"));
                    }
                    case CREATED: {
                        throw new NIllegalStateException(NMsg.ofC("still created"));
                    }
                    case CANCELLED: {
                        throw new NCancelException(NMsg.ofC("cancelled"));
                    }
                    case FAILED_ATTEMPT: {
                        throw new NIllegalStateException(NMsg.ofC("still failed attempt"));
                    }
                    case RETRYING: {
                        throw new NIllegalStateException(NMsg.ofC("still retrying"));
                    }
                }
                return result;
            }
        };
    }

    @Override
    public void callAsync() {
    }

    @Override
    public Future<NRetryResult<T>> callFuture() {
        ExecutorService executor = NConcurrent.executorService(); // or your own
        return executor.submit(() -> {
            T result = call();
            return newCallResult();
        });
    }
}
