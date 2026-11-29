package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NSagaModel;
import net.thevpc.nuts.concurrent.NSagaStore;

/**
 * In-memory reference store (node-local): copies in and out, atomic compare-and-save.
 */
public class NSagaStoreMemory implements NSagaStore {
    private final NCasMemoryMap<NSagaModel> values = new NCasMemoryMap<>(
            NSagaModel::copy, NSagaModel::id, NSagaModel::version, (x, v) -> x.version(v));

    @Override
    public NSagaModel load(String id) {
        return values.load(id);
    }

    @Override
    public void save(NSagaModel model) {
        values.save(model);
    }

    @Override
    public boolean compareAndSave(NSagaModel next, long expectedVersion) {
        return values.compareAndSave(next, expectedVersion);
    }

    @Override
    public boolean delete(String id) {
        return values.delete(id);
    }
}
