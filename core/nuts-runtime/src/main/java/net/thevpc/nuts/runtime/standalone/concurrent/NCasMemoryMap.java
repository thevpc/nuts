package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.util.NAssert;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import java.util.function.UnaryOperator;

/**
 * Shared in-memory backend of the reference (memory) stores: copies in and out, versions
 * maintained by the map, real atomic compare-and-save. Same contract as the JDBC base.
 */
final class NCasMemoryMap<M> {
    private final Map<String, M> values = new HashMap<>();
    private final UnaryOperator<M> copy;
    private final Function<M, String> id;
    private final ToLongFunction<M> version;
    private final BiConsumer<M, Long> setVersion;

    NCasMemoryMap(UnaryOperator<M> copy, Function<M, String> id, ToLongFunction<M> version, BiConsumer<M, Long> setVersion) {
        this.copy = copy;
        this.id = id;
        this.version = version;
        this.setVersion = setVersion;
    }

    private static String key(String id) {
        return id == null ? "" : id;
    }

    M load(String id) {
        synchronized (values) {
            M m = values.get(key(id));
            return m == null ? null : copy.apply(m);
        }
    }

    void save(M model) {
        NAssert.requireNamedNonNull(model, "model");
        synchronized (values) {
            String k = key(id.apply(model));
            M old = values.get(k);
            M c = copy.apply(model);
            setVersion.accept(c, old == null ? 1L : version.applyAsLong(old) + 1);
            values.put(k, c);
        }
    }

    boolean compareAndSave(M next, long expectedVersion) {
        NAssert.requireNamedNonNull(next, "model");
        synchronized (values) {
            String k = key(id.apply(next));
            M old = values.get(k);
            long current = old == null ? 0 : version.applyAsLong(old);
            if (current != expectedVersion) {
                return false;
            }
            M c = copy.apply(next);
            setVersion.accept(c, expectedVersion + 1);
            values.put(k, c);
            return true;
        }
    }

    boolean delete(String id) {
        synchronized (values) {
            return values.remove(key(id)) != null;
        }
    }
}
