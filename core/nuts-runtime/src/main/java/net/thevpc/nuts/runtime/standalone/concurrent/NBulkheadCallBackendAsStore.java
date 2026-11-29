package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NBulkheadCallBackend;
import net.thevpc.nuts.concurrent.NBulkheadCallModel;
import net.thevpc.nuts.concurrent.NBulkheadCallStore;
import net.thevpc.nuts.concurrent.NBulkheadMetrics;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.NAssert;
import net.thevpc.nuts.util.NOptional;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cluster-wide bulkhead: the permits that are held live in the {@link NBulkheadCallStore} row of the
 * bulkhead, as {@code (permit id, owner node, lease deadline)} entries, and every acquire/release is a
 * compare-and-save. Two nodes sharing the store therefore share the {@code maxConcurrent} limit.
 * <ul>
 *     <li>a permit is a <b>lease</b> ({@code permitExpiry}, default 5 min) renewed in the background while
 *     the call runs, so a node that crashes frees its permits when the leases run out, and a long call does
 *     not lose its permit;</li>
 *     <li>{@link #release} is idempotent (an unknown or already released permit is a no-op), unlike a
 *     semaphore whose double release inflates the limit;</li>
 *     <li>when the store cannot be committed to (sustained contention) the acquire is <b>rejected</b>: a
 *     bulkhead fails closed;</li>
 *     <li>waiting for a permit polls the store with a jittered pause (a plain table has no notification);</li>
 *     <li>the counters of {@link #getMetrics} (totals, max wait/hold) are node-local; {@code activeCalls} and
 *     {@code availableSlots} are cluster-wide. Deadlines are absolute local epoch millis (NTP assumption,
 *     like every lease of the concurrent tools).</li>
 * </ul>
 *
 * @since 1.2.0
 */
public class NBulkheadCallBackendAsStore implements NBulkheadCallBackend {
    private static final int MAX_ATTEMPTS = 200;
    private static final long DEFAULT_LEASE_MS = 5 * 60_000L;
    private static final long MAX_POLL_MS = 100;
    private static final ScheduledExecutorService RENEWERS = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "nuts-bulkhead-renewer");
        t.setDaemon(true);
        return t;
    });

    private final NBulkheadCallStore store;
    private final String node = UUID.randomUUID().toString();
    private final ConcurrentHashMap<String, Stats> stats = new ConcurrentHashMap<>();

    public NBulkheadCallBackendAsStore(NBulkheadCallStore store) {
        this.store = NAssert.requireNamedNonNull(store, "store");
    }

    public NBulkheadCallStore store() {
        return store;
    }

    private static final class Stats {
        final AtomicLong acquired = new AtomicLong();
        final AtomicLong released = new AtomicLong();
        final AtomicLong rejected = new AtomicLong();
        final AtomicLong maxWait = new AtomicLong();
        final AtomicLong maxHold = new AtomicLong();

        static void max(AtomicLong a, long v) {
            long c;
            do {
                c = a.get();
                if (v <= c) {
                    return;
                }
            } while (!a.compareAndSet(c, v));
        }
    }

    private Stats stats(String id) {
        return stats.computeIfAbsent(id, k -> new Stats());
    }

    private static final class StorePermit implements NBulkheadPermit {
        final String bulkheadId;
        final String permitId;
        final long acquiredAt;
        volatile ScheduledFuture<?> renewal;

        StorePermit(String bulkheadId, String permitId, long acquiredAt) {
            this.bulkheadId = bulkheadId;
            this.permitId = permitId;
            this.acquiredAt = acquiredAt;
        }

        @Override
        public String bulkheadId() {
            return bulkheadId;
        }

        @Override
        public String permitId() {
            return permitId;
        }

        @Override
        public long acquiredAt() {
            return acquiredAt;
        }
    }

    @Override
    public NOptional<NBulkheadPermit> tryAcquire(String bulkheadId, int maxConcurrent) {
        NBulkheadPermit p = acquireOnce(bulkheadId, maxConcurrent);
        if (p == null) {
            stats(bulkheadId).rejected.incrementAndGet();
            return NOptional.ofEmpty();
        }
        return NOptional.of(p);
    }

    @Override
    public NOptional<NBulkheadPermit> tryAcquire(String bulkheadId, int maxConcurrent, NDuration timeout) {
        long start = System.currentTimeMillis();
        long deadline = Long.MAX_VALUE;
        if (timeout != null) {
            long t = timeout.toMillis();
            deadline = t >= Long.MAX_VALUE - start ? Long.MAX_VALUE : start + Math.max(0, t);
        }
        long pause = 5;
        while (true) {
            NBulkheadPermit p = acquireOnce(bulkheadId, maxConcurrent);
            if (p != null) {
                Stats.max(stats(bulkheadId).maxWait, System.currentTimeMillis() - start);
                return NOptional.of(p);
            }
            long now = System.currentTimeMillis();
            if (now >= deadline) {
                stats(bulkheadId).rejected.incrementAndGet();
                return NOptional.ofEmpty();
            }
            try {
                long wait = Math.min(pause, Math.max(1, deadline - now));
                Thread.sleep(ThreadLocalRandom.current().nextLong(wait / 2 + 1, wait + 1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                stats(bulkheadId).rejected.incrementAndGet();
                return NOptional.ofEmpty();
            }
            pause = Math.min(MAX_POLL_MS, pause * 2);
        }
    }

    /**
     * one admission decision: null when the bulkhead is full or the store stayed contended
     */
    private NBulkheadPermit acquireOnce(String id, int max) {
        int limit = Math.max(1, max);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            long now = System.currentTimeMillis();
            NBulkheadCallModel m = store.load(id);
            long expected;
            if (m == null) {
                m = new NBulkheadCallModel(id).maxConcurrent(limit);
                expected = 0;
            } else {
                expected = m.version();
            }
            List<NBulkheadPermits.Holder> live = NBulkheadPermits.parse(m.permits());
            NBulkheadPermits.dropExpired(live, now);
            if (live.size() >= limit) {
                return null;
            }
            long lease = leaseMs(m);
            String permitId = UUID.randomUUID().toString();
            live.add(new NBulkheadPermits.Holder(permitId, node, now, now + lease));
            m.permits(NBulkheadPermits.format(live));
            if (store.compareAndSave(m, expected)) {
                StorePermit p = new StorePermit(id, permitId, now);
                startRenewal(p, lease);
                stats(id).acquired.incrementAndGet();
                return p;
            }
            if (!NConcurrentCas.backoff(Math.min(attempt, 5))) {
                return null;
            }
        }
        return null; // fail closed
    }

    private static long leaseMs(NBulkheadCallModel m) {
        NDuration d = m.permitExpiry();
        long ms = d == null ? DEFAULT_LEASE_MS : d.toMillis();
        return ms <= 0 ? DEFAULT_LEASE_MS : ms;
    }

    private void startRenewal(StorePermit p, long leaseMs) {
        long period = Math.max(10, leaseMs / 3);
        p.renewal = RENEWERS.scheduleWithFixedDelay(() -> {
            try {
                if (!renew(p)) {
                    cancel(p);
                }
            } catch (RuntimeException e) {
                // transient store error: the next tick retries, the lease is three periods long
            }
        }, period, period, TimeUnit.MILLISECONDS);
    }

    private static void cancel(StorePermit p) {
        ScheduledFuture<?> r = p.renewal;
        p.renewal = null;
        if (r != null) {
            r.cancel(false);
        }
    }

    /**
     * extends the lease of a held permit; false when it is gone (expired and cleaned by another node)
     */
    private boolean renew(StorePermit p) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            NBulkheadCallModel m = store.load(p.bulkheadId);
            if (m == null) {
                return false;
            }
            List<NBulkheadPermits.Holder> live = NBulkheadPermits.parse(m.permits());
            NBulkheadPermits.Holder h = NBulkheadPermits.find(live, p.permitId);
            if (h == null) {
                return false;
            }
            h.leaseUntil = System.currentTimeMillis() + leaseMs(m);
            m.permits(NBulkheadPermits.format(live));
            if (store.compareAndSave(m, m.version())) {
                return true;
            }
            NConcurrentCas.backoff(Math.min(attempt, 5));
        }
        return true; // contended, not lost: keep trying on the next tick
    }

    @Override
    public void release(NBulkheadPermit permit) {
        if (permit == null) {
            return;
        }
        if (permit instanceof StorePermit) {
            cancel((StorePermit) permit);
        }
        String id = permit.bulkheadId();
        boolean removed = false;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            NBulkheadCallModel m = store.load(id);
            if (m == null) {
                break;
            }
            List<NBulkheadPermits.Holder> live = NBulkheadPermits.parse(m.permits());
            if (NBulkheadPermits.find(live, permit.permitId()) == null) {
                break; // already released or expired: idempotent
            }
            NBulkheadPermits.remove(live, permit.permitId());
            m.permits(NBulkheadPermits.format(live));
            if (store.compareAndSave(m, m.version())) {
                removed = true;
                break;
            }
            NConcurrentCas.backoff(Math.min(attempt, 5));
        }
        if (removed) {
            Stats s = stats(id);
            s.released.incrementAndGet();
            Stats.max(s.maxHold, System.currentTimeMillis() - permit.acquiredAt());
        }
    }

    @Override
    public NBulkheadMetrics getMetrics(String bulkheadId) {
        NBulkheadCallModel m = store.load(bulkheadId);
        Stats s = stats(bulkheadId);
        int max = m == null ? 0 : m.maxConcurrent();
        int active = 0;
        if (m != null) {
            List<NBulkheadPermits.Holder> live = NBulkheadPermits.parse(m.permits());
            NBulkheadPermits.dropExpired(live, System.currentTimeMillis());
            active = live.size();
        }
        return new NBulkheadMetrics(bulkheadId, max, active, Math.max(0, max - active),
                s.acquired.get(), s.released.get(), s.rejected.get(), s.maxWait.get(), s.maxHold.get());
    }

    @Override
    public int cleanupExpired(String bulkheadId, NDuration expiryDuration) {
        long expiryMs = expiryDuration == null ? -1 : expiryDuration.toMillis();
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            NBulkheadCallModel m = store.load(bulkheadId);
            if (m == null) {
                return 0;
            }
            long now = System.currentTimeMillis();
            List<NBulkheadPermits.Holder> live = NBulkheadPermits.parse(m.permits());
            int before = live.size();
            for (Iterator<NBulkheadPermits.Holder> it = live.iterator(); it.hasNext(); ) {
                NBulkheadPermits.Holder h = it.next();
                if (h.leaseUntil <= now || (expiryMs > 0 && now - h.acquiredAt >= expiryMs)) {
                    it.remove();
                }
            }
            int removed = before - live.size();
            if (removed == 0) {
                return 0;
            }
            m.permits(NBulkheadPermits.format(live));
            if (store.compareAndSave(m, m.version())) {
                return removed;
            }
            NConcurrentCas.backoff(Math.min(attempt, 5));
        }
        return 0;
    }
}
