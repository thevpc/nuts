package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NCachedValueModel;
import net.thevpc.nuts.concurrent.NCachedValueStore;

/**
 * In-memory reference store (node-local): copies in and out, atomic compare-and-save.
 */
public class NCachedValueStoreMemory implements NCachedValueStore {
    private final NCasMemoryMap<NCachedValueModel> values = new NCasMemoryMap<>(
            NCachedValueModel::copy, NCachedValueModel::id, NCachedValueModel::version, (x, v) -> x.version(v));

    @Override
    public NCachedValueModel load(String id) {
        return values.load(id);
    }

    @Override
    public void save(NCachedValueModel model) {
        values.save(model);
    }

    @Override
    public boolean compareAndSave(NCachedValueModel next, long expectedVersion) {
        return values.compareAndSave(next, expectedVersion);
    }

    @Override
    public boolean delete(String id) {
        return values.delete(id);
    }
}
