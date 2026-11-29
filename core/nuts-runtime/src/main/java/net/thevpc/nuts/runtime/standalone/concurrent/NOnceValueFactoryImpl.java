package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.util.NAssert;
import net.thevpc.nuts.util.NBlankable;

import java.util.UUID;
import java.util.function.Supplier;

public class NOnceValueFactoryImpl implements NOnceValueFactory {
    private final NOnceValueStore store;

    public NOnceValueFactoryImpl(NOnceValueStore store) {
        this.store = store;
    }

    @Override
    public NOnceValueFactory withStore(NOnceValueStore store) {
        if (store == this.store) {
            return this;
        }
        return new NOnceValueFactoryImpl(store);
    }

    @Override
    public NOnceValueStore store() {
        return store;
    }

    @Override
    public <T> NOnceValue<T> of(Supplier<T> supplier) {
        return of(null, supplier);
    }

    @Override
    public <T> NOnceValue<T> of(String id, Supplier<T> supplier) {
        // a blank id gives an anonymous, node-local value (never shared: no store access);
        // an explicit id gives a store-backed, cluster-safe value
        if (NBlankable.isBlank(id)) {
            return new NOnceValueLocalImpl<>(UUID.randomUUID().toString(), NAssert.requireNamedNonNull(supplier, "supplier"), store);
        }
        return new NOnceValueImpl<>(id, NAssert.requireNamedNonNull(supplier, "supplier"), store);
    }

    public NOnceValueModel load(String id) {
        return store.load(id);
    }

    public void save(NOnceValueModel rateLimitValue) {
        store.save(rateLimitValue);
    }
}
