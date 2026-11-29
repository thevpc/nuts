package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NWorkBalancerModel;
import net.thevpc.nuts.concurrent.NWorkBalancerStore;

/**
 * In-memory reference store (node-local): copies in and out, atomic compare-and-save.
 */
public class NWorkBalancerStoreMemory implements NWorkBalancerStore {
    private final NCasMemoryMap<NWorkBalancerModel> values = new NCasMemoryMap<>(
            NWorkBalancerModel::copy, NWorkBalancerModel::id, NWorkBalancerModel::version, (x, v) -> x.version(v));

    @Override
    public NWorkBalancerModel load(String id) {
        return values.load(id);
    }

    @Override
    public void save(NWorkBalancerModel model) {
        values.save(model);
    }

    @Override
    public boolean compareAndSave(NWorkBalancerModel next, long expectedVersion) {
        return values.compareAndSave(next, expectedVersion);
    }

    @Override
    public boolean delete(String id) {
        return values.delete(id);
    }
}
