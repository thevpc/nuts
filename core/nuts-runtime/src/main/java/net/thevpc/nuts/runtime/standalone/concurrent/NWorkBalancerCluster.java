package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NWorkBalancerModel;
import net.thevpc.nuts.concurrent.NWorkBalancerModelContext;
import net.thevpc.nuts.concurrent.NWorkBalancerStore;

import java.io.UnsupportedEncodingException;
import java.lang.ref.WeakReference;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Cluster mode of a work balancer: a heartbeat through the balancer's store row.
 * <p>
 * Why a heartbeat and not a counter per job: a balancer decides on every job, so a database write per
 * job (or a shared round-robin counter) would put a round trip and a single point of contention on the hot
 * path, and the decision would still be stale by the time the job started. What a strategy needs is "how busy
 * is each worker, fleet-wide, roughly now": every {@code intervalMs} each node publishes its own per-worker
 * snapshot and reads everybody else's in one load plus one conditional write (compare-and-save, retried), so
 * the cost is per node per period, independent of the job rate. A strategy sees its own jobs exactly and the
 * others' with at most one period of delay; entries older than three periods (a crashed or stopped node) are
 * ignored and pruned by the next writer.
 * <p>
 * Limits: one row for all nodes means the writes of N nodes contend (retried with jitter, fine for tens of
 * nodes at a 2 s period); timestamps are the writer's local clock (NTP assumption).
 */
final class NWorkBalancerCluster {
    static final long DEFAULT_INTERVAL_MS = 2000;
    private static final int MAX_ATTEMPTS = 30;

    private static final ScheduledExecutorService EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "nuts-workbalancer-heartbeat");
        t.setDaemon(true);
        return t;
    });

    static final class Entry {
        final String node;
        final String worker;
        final long active;
        final long total;
        final long succeeded;
        final long failed;
        final long completedNanos;
        final long updatedAt;

        Entry(String node, String worker, long active, long total, long succeeded, long failed, long completedNanos, long updatedAt) {
            this.node = node;
            this.worker = worker;
            this.active = active;
            this.total = total;
            this.succeeded = succeeded;
            this.failed = failed;
            this.completedNanos = completedNanos;
            this.updatedAt = updatedAt;
        }
    }

    private final NWorkBalancerStore store;
    private final String id;
    private final String node = UUID.randomUUID().toString();
    private final long intervalMs;
    private final Supplier<List<Entry>> local;
    private final Supplier<NWorkBalancerModel> seed;
    private volatile List<Entry> others = Collections.emptyList();
    private volatile NWorkBalancerModelContext sharedContext;
    private volatile ScheduledFuture<?> heartbeat;

    NWorkBalancerCluster(NWorkBalancerStore store, String id, long intervalMs, Supplier<List<Entry>> local, Supplier<NWorkBalancerModel> seed) {
        this.store = store;
        this.id = id;
        this.intervalMs = Math.max(20, intervalMs);
        this.local = local;
        this.seed = seed;
    }

    String node() {
        return node;
    }

    long ttlMs() {
        return intervalMs * 3;
    }

    /**
     * first synchronous exchange, then the periodic one
     */
    void start() {
        beat();
        final WeakReference<NWorkBalancerCluster> ref = new WeakReference<>(this);
        heartbeat = EXECUTOR.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                NWorkBalancerCluster c = ref.get();
                if (c == null) {
                    // the balancer was dropped without close(): stop publishing
                    throw new IllegalStateException("balancer collected");
                }
                try {
                    c.beat();
                } catch (RuntimeException e) {
                    // transient store error: the cached view ages out, the next period tries again
                }
            }
        }, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    /**
     * stops publishing and removes this node's entries (best effort)
     */
    void stop() {
        ScheduledFuture<?> h = heartbeat;
        heartbeat = null;
        if (h != null) {
            h.cancel(false);
        }
        try {
            for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
                NWorkBalancerModel m = store.load(id);
                if (m == null) {
                    return;
                }
                List<Entry> all = parse(m.nodes());
                int before = all.size();
                all.removeIf(e -> e.node.equals(node));
                if (all.size() == before) {
                    return;
                }
                m.nodes(format(all));
                if (store.compareAndSave(m, m.version())) {
                    return;
                }
                NConcurrentCas.backoff(Math.min(attempt, 5));
            }
        } catch (RuntimeException e) {
            // the entries expire by themselves after three periods
        }
        others = Collections.emptyList();
    }

    /**
     * publishes this node's snapshot and refreshes the view of the others
     *
     * @return false when the store stayed contended (the previous view is kept)
     */
    boolean beat() {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            long now = System.currentTimeMillis();
            NWorkBalancerModel m = store.load(id);
            long expected;
            if (m == null) {
                m = seed.get();
                expected = 0;
            } else {
                expected = m.version();
            }
            List<Entry> kept = parse(m.nodes());
            final long ttl = ttlMs();
            kept.removeIf(e -> e.node.equals(node) || now - e.updatedAt > ttl);
            List<Entry> merged = new ArrayList<>(kept);
            for (Entry e : local.get()) {
                merged.add(new Entry(node, e.worker, e.active, e.total, e.succeeded, e.failed, e.completedNanos, now));
            }
            m.nodes(format(merged));
            if (store.compareAndSave(m, expected)) {
                others = Collections.unmodifiableList(kept);
                NWorkBalancerModelContext c = m.context();
                sharedContext = c == null ? null : c.copy();
                return true;
            }
            NConcurrentCas.backoff(Math.min(attempt, 5));
        }
        return false;
    }

    /**
     * jobs the other nodes run on {@code worker}, as of their last heartbeat; stale entries do not count
     */
    long othersActive(String worker) {
        long now = System.currentTimeMillis();
        long ttl = ttlMs();
        long sum = 0;
        for (Entry e : others) {
            if (e.worker.equals(worker) && now - e.updatedAt <= ttl) {
                sum += e.active;
            }
        }
        return sum;
    }

    /**
     * the shared variables as of the last exchange (null before the first one)
     */
    NWorkBalancerModelContext sharedContext() {
        return sharedContext;
    }

    /**
     * compare-and-save merge of the shared variables, so two nodes writing different variables both win
     */
    NWorkBalancerModelContext updateContext(java.util.function.Consumer<NWorkBalancerModelContext> change) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            NWorkBalancerModel m = store.load(id);
            long expected;
            if (m == null) {
                m = seed.get();
                expected = 0;
            } else {
                expected = m.version();
            }
            NWorkBalancerModelContext c = m.context() == null ? new NWorkBalancerModelContext() : m.context().copy();
            change.accept(c);
            m.context(c);
            if (store.compareAndSave(m, expected)) {
                sharedContext = c.copy();
                return c;
            }
            NConcurrentCas.backoff(Math.min(attempt, 5));
        }
        throw new net.thevpc.nuts.util.NIllegalStateException(net.thevpc.nuts.text.NMsg.ofC("work balancer %s: could not store its shared variables after %s attempts (concurrent updates)", id, MAX_ATTEMPTS));
    }

    // ---- encoding: node,worker,active,total,succeeded,failed,completedNanos,updatedAt ; ... ----

    static List<Entry> parse(String s) {
        List<Entry> all = new ArrayList<>();
        if (s == null || s.isEmpty()) {
            return all;
        }
        for (String part : s.split(";")) {
            String[] f = part.split(",");
            if (f.length != 8) {
                continue;
            }
            try {
                all.add(new Entry(f[0], URLDecoder.decode(f[1], "UTF-8"), Long.parseLong(f[2]), Long.parseLong(f[3]),
                        Long.parseLong(f[4]), Long.parseLong(f[5]), Long.parseLong(f[6]), Long.parseLong(f[7])));
            } catch (NumberFormatException | UnsupportedEncodingException e) {
                // a damaged entry is dropped rather than wedging the balancer
            }
        }
        return all;
    }

    static String format(List<Entry> entries) {
        if (entries.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Entry e : entries) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            String w;
            try {
                w = URLEncoder.encode(e.worker, "UTF-8");
            } catch (UnsupportedEncodingException x) {
                throw new IllegalStateException(x);
            }
            sb.append(e.node).append(',').append(w).append(',').append(e.active).append(',').append(e.total).append(',')
                    .append(e.succeeded).append(',').append(e.failed).append(',').append(e.completedNanos).append(',').append(e.updatedAt);
        }
        return sb.toString();
    }
}
