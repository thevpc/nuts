package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.util.*;

import java.util.UUID;
import java.util.function.Supplier;

public class NCachedValueFactoryImpl implements NCachedValueFactory {
    private NCachedValueStore store;

    public NCachedValueFactoryImpl(NCachedValueStore store) {
        this.store = store;
    }

    @Override
    public NCachedValueStore store() {
        return store;
    }

    @Override
    public NCachedValueFactory withStore(NCachedValueStore store) {
        return new NCachedValueFactoryImpl(store);
    }


    @Override
    public <T> NCachedValue<T> of(Supplier<T> supplier) {
        return of(null, supplier);
    }

    /**
     * A blank id gives an anonymous, node-local value (it can never be shared, so it does not
     * touch the store); an explicit id gives a store-backed, cluster-safe value.
     */
    @Override
    public <T> NCachedValue<T> of(String id, Supplier<T> supplier) {
        if (NBlankable.isBlank(id)) {
            return new NCachedValueLocalImpl<>(UUID.randomUUID().toString(), NAssert.requireNamedNonNull(supplier, "supplier"), this);
        }
        return new NCachedValueImpl<>(id, NAssert.requireNamedNonNull(supplier, "supplier"), this);
    }

    public NCachedValueModel load(String id) {
        return store.load(id);
    }

    public void save(NCachedValueModel rateLimitValue) {
        store.save(rateLimitValue);
    }
}
