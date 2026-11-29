package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.util.NBlankable;

import java.util.UUID;

public class NBulkheadCallFactoryImpl implements NBulkheadCallFactory {
    private NBulkheadCallBackend backend;
    private NBulkheadCallStore store;

    public NBulkheadCallFactoryImpl(NBulkheadCallBackend backend, NBulkheadCallStore store) {
        this.backend = backend;
        this.store = store;
    }

    @Override
    public <T> NBulkheadCall<T> bulkheadCall(NCallable<T> callable) {
        return bulkheadCall(null, callable);
    }

    @Override
    public <T> NBulkheadCall<T> bulkheadCall(String id, NCallable<T> callable) {
        return new NBulkheadCallImpl<>(
                NBlankable.isBlank(id) ? UUID.randomUUID().toString() : id,
                callable,
                store, backend
        );
    }

    @Override
    public NBulkheadCallFactory withStore(NBulkheadCallStore store) {
        if (store == null || store == this.store) {
            return this;
        }
        // The default backend is a JVM semaphore, which cannot be shared. A caller that gives a store
        // wants its state shared too, so the permits move into that store; an explicit
        // withBackend(...) is never replaced.
        NBulkheadCallBackend b = backend instanceof NBulkheadCallBackendAsSemaphore
                ? new NBulkheadCallBackendAsStore(store)
                : backend;
        return new NBulkheadCallFactoryImpl(b, store);
    }

    @Override
    public NBulkheadCallFactory withBackend(NBulkheadCallBackend backend) {
        return new NBulkheadCallFactoryImpl(backend == null ? this.backend : backend, store);
    }

    @Override
    public NBulkheadCallBackend backend() {
        return backend;
    }

    @Override
    public NBulkheadCallStore store() {
        return store;
    }


}
