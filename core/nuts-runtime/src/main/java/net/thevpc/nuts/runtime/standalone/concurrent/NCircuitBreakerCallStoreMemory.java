package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NCircuitBreakerCallModel;
import net.thevpc.nuts.concurrent.NCircuitBreakerCallStore;

/**
 * In-memory reference store (node-local): copies in and out, atomic compare-and-save.
 */
public class NCircuitBreakerCallStoreMemory implements NCircuitBreakerCallStore {
    private final NCasMemoryMap<NCircuitBreakerCallModel> values = new NCasMemoryMap<>(
            NCircuitBreakerCallModel::copy, NCircuitBreakerCallModel::id, NCircuitBreakerCallModel::version, (x, v) -> x.version(v));

    @Override
    public NCircuitBreakerCallModel load(String id) {
        return values.load(id);
    }

    @Override
    public void save(NCircuitBreakerCallModel model) {
        values.save(model);
    }

    @Override
    public boolean compareAndSave(NCircuitBreakerCallModel next, long expectedVersion) {
        return values.compareAndSave(next, expectedVersion);
    }

    @Override
    public boolean delete(String id) {
        return values.delete(id);
    }
}
