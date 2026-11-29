package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NOnceValueModel;
import net.thevpc.nuts.concurrent.NOnceValueStore;

/**
 * In-memory reference store (node-local): copies in and out, atomic compare-and-save.
 */
public class NOnceValueStoreMemory implements NOnceValueStore {
    private final NCasMemoryMap<NOnceValueModel> values = new NCasMemoryMap<>(
            NOnceValueModel::copy, NOnceValueModel::id, NOnceValueModel::version, (x, v) -> x.version(v));

    @Override
    public NOnceValueModel load(String id) {
        return values.load(id);
    }

    @Override
    public void save(NOnceValueModel model) {
        values.save(model);
    }

    @Override
    public boolean compareAndSave(NOnceValueModel next, long expectedVersion) {
        return values.compareAndSave(next, expectedVersion);
    }

    @Override
    public boolean delete(String id) {
        return values.delete(id);
    }
}
