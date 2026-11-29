package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NRateLimitValueModel;
import net.thevpc.nuts.concurrent.NRateLimitValueStore;
import net.thevpc.nuts.util.NAssert;

import java.util.HashMap;
import java.util.Map;

/**
 * In-memory reference implementation. Every operation runs under the store's own lock;
 * {@link #compareAndSave(NRateLimitValueModel, long)} is a real atomic compare-and-swap.
 */
public class NRateLimitValueStoreMemory implements NRateLimitValueStore {
    private final Map<String, NRateLimitValueModel> values = new HashMap<>();

    @Override
    public NRateLimitValueModel load(String id) {
        if (id == null) {
            id = "";
        }
        synchronized (values) {
            NRateLimitValueModel m = values.get(id);
            return m == null ? null : m.copy();
        }
    }

    @Override
    public void save(NRateLimitValueModel model) {
        NAssert.requireNamedNonNull(model, "model");
        synchronized (values) {
            NRateLimitValueModel old = values.get(model.id());
            values.put(model.id(), model.copy().version(old == null ? 1 : old.version() + 1));
        }
    }

    @Override
    public boolean compareAndSave(NRateLimitValueModel next, long expectedVersion) {
        NAssert.requireNamedNonNull(next, "model");
        synchronized (values) {
            NRateLimitValueModel old = values.get(next.id());
            long current = old == null ? 0 : old.version();
            if (current != expectedVersion) {
                return false;
            }
            values.put(next.id(), next.copy().version(expectedVersion + 1));
            return true;
        }
    }

    @Override
    public boolean delete(String id) {
        synchronized (values) {
            return values.remove(id) != null;
        }
    }
}
