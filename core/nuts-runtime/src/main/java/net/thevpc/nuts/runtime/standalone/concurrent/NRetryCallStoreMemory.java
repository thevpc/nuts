package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NRetryCallModel;
import net.thevpc.nuts.concurrent.NRetryCallStore;

/**
 * In-memory reference store (node-local): copies in and out, atomic compare-and-save.
 */
public class NRetryCallStoreMemory implements NRetryCallStore {
    private final NCasMemoryMap<NRetryCallModel> values = new NCasMemoryMap<>(
            NRetryCallModel::copy, NRetryCallModel::id, NRetryCallModel::version, (x, v) -> x.version(v));

    @Override
    public NRetryCallModel load(String id) {
        return values.load(id);
    }

    @Override
    public void save(NRetryCallModel model) {
        values.save(model);
    }

    @Override
    public boolean compareAndSave(NRetryCallModel next, long expectedVersion) {
        return values.compareAndSave(next, expectedVersion);
    }

    @Override
    public boolean delete(String id) {
        return values.delete(id);
    }
}
