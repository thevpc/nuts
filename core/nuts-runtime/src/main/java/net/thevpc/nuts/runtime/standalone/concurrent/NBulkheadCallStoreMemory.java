package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NBulkheadCallModel;
import net.thevpc.nuts.concurrent.NBulkheadCallStore;

/**
 * In-memory reference store (node-local): copies in and out, atomic compare-and-save.
 */
public class NBulkheadCallStoreMemory implements NBulkheadCallStore {
    private final NCasMemoryMap<NBulkheadCallModel> values = new NCasMemoryMap<>(
            NBulkheadCallModel::copy, NBulkheadCallModel::id, NBulkheadCallModel::version, (x, v) -> x.version(v));

    @Override
    public NBulkheadCallModel load(String id) {
        return values.load(id);
    }

    @Override
    public void save(NBulkheadCallModel model) {
        values.save(model);
    }

    @Override
    public boolean compareAndSave(NBulkheadCallModel next, long expectedVersion) {
        return values.compareAndSave(next, expectedVersion);
    }

    @Override
    public boolean delete(String id) {
        return values.delete(id);
    }
}
