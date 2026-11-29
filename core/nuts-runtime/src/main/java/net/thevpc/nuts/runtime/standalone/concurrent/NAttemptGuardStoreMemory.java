package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NAttemptGuardModel;
import net.thevpc.nuts.concurrent.NAttemptGuardStore;
import net.thevpc.nuts.util.NAssert;

import java.util.HashMap;
import java.util.Map;

/**
 * In-memory reference store (node-local): atomic compare-and-save under its own lock.
 */
public class NAttemptGuardStoreMemory implements NAttemptGuardStore {
    private final Map<String, NAttemptGuardModel> values = new HashMap<>();

    @Override
    public NAttemptGuardModel load(String id) {
        synchronized (values) {
            NAttemptGuardModel m = values.get(id == null ? "" : id);
            return m == null ? null : m.copy();
        }
    }

    @Override
    public boolean compareAndSave(NAttemptGuardModel next, long expectedVersion) {
        NAssert.requireNamedNonNull(next, "model");
        synchronized (values) {
            NAttemptGuardModel old = values.get(next.id());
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
            return values.remove(id == null ? "" : id) != null;
        }
    }
}
