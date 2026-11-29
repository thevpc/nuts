package net.thevpc.nuts.core.test.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.runtime.standalone.concurrent.NLockStoreMemory;
import net.thevpc.nuts.runtime.standalone.concurrent.NStoreNLock;
import net.thevpc.nuts.time.NDuration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Regressions found while assessing the whole {@code net.thevpc.nuts.concurrent} package
 * (see notes/nuts-concurrent-assessment.md).
 */
public class ConcurrentAssessmentFixesTest {

    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    private static NRateLimitValue limiter(String id, NRateLimitDefaultStrategy strategy, int capacity, long millis) {
        return NRateLimitValueFactory.ofMem().ofBuilder(id)
                .withLimit("r").withCapacity(capacity).withDuration(NDuration.ofMillis(millis)).withStrategy(strategy).end()
                .build();
    }

    // ---- rate limit: the strategy of a rule is honoured (the dispatch used the rule id) ----

    @Test
    public void leakyBucketRefillsContinuously() throws Exception {
        // 2 tokens per 400 ms = one token every 200 ms. A plain bucket (the old behaviour of every
        // rule) returns nothing before the whole period is over.
        NRateLimitValue l = limiter("leaky-" + System.nanoTime(), NRateLimitDefaultStrategy.LEAKY_BUCKET, 2, 400);
        Assertions.assertTrue(l.take().success());
        Assertions.assertTrue(l.take().success());
        Assertions.assertFalse(l.take().success());
        Thread.sleep(260);
        Assertions.assertTrue(l.take().success(), "one token leaked back after ~200 ms");
        Assertions.assertFalse(l.take().success());
    }

    @Test
    public void fixedWindowHasNoNullPointerOnFirstUse() {
        NRateLimitValue l = limiter("fixed-" + System.nanoTime(), NRateLimitDefaultStrategy.FIXED_WINDOW, 2, 5000);
        Assertions.assertTrue(l.take().success());
        Assertions.assertTrue(l.take().success());
        NRateLimitValueResult r = l.take();
        Assertions.assertFalse(r.success());
        Assertions.assertNotNull(r.retryAfter());
        Assertions.assertTrue(r.retryAfter().toMillis() > 0 && r.retryAfter().toMillis() <= 5000);
    }

    @Test
    public void slidingWindowSlides() throws Exception {
        NRateLimitValue l = limiter("sliding-" + System.nanoTime(), NRateLimitDefaultStrategy.SLIDING_WINDOW, 2, 300);
        Assertions.assertTrue(l.take().success());
        Assertions.assertTrue(l.take().success());
        Assertions.assertFalse(l.take().success());
        Thread.sleep(350);
        Assertions.assertTrue(l.take().success());
    }

    @Test
    public void bucketRetryAfterIsTheEndOfThePeriod() throws Exception {
        // the bucket gives its tokens back by whole periods: "retry in a fraction of a period"
        // would send the client back for another rejection
        NRateLimitValue l = limiter("bucket-" + System.nanoTime(), NRateLimitDefaultStrategy.BUCKET, 2, 1200);
        Assertions.assertTrue(l.take().success());
        Assertions.assertTrue(l.take().success());
        NRateLimitValueResult r = l.take();
        Assertions.assertFalse(r.success());
        long ra = r.retryAfter().toMillis();
        Assertions.assertTrue(ra > 700 && ra <= 1200, "retryAfter=" + ra);
        Thread.sleep(ra + 60);
        Assertions.assertTrue(l.take().success(), "after retryAfter the call goes through");
    }

    @Test
    public void unrelatedLimitersDoNotSerialiseEachOther() throws Exception {
        // the old node-local lock was the store itself: a slow store call for one id blocked all ids
        final CountDownLatch inside = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final NRateLimitValueStore mem = NRateLimitValueFactory.ofMem().store();
        NRateLimitValueStore slow = new NRateLimitValueStore() {
            public NRateLimitValueModel load(String id) {
                if (id.startsWith("slow-")) {
                    inside.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return mem.load(id);
            }

            public void save(NRateLimitValueModel m) {
                mem.save(m);
            }

            public boolean compareAndSave(NRateLimitValueModel m, long v) {
                return mem.compareAndSave(m, v);
            }

            public boolean delete(String id) {
                return mem.delete(id);
            }
        };
        NRateLimitValueFactory f = NRateLimitValueFactory.of(slow);
        NRateLimitValue a = f.ofBuilder("slow-1").withLimit("r", 5, NDuration.ofSeconds(10)).build();
        NRateLimitValue b = f.ofBuilder("fast-1").withLimit("r", 5, NDuration.ofSeconds(10)).build();
        ExecutorService ex = Executors.newFixedThreadPool(2);
        try {
            Future<?> slowTake = ex.submit(() -> a.take());
            Assertions.assertTrue(inside.await(2, TimeUnit.SECONDS));
            long t0 = System.nanoTime();
            Future<NRateLimitValueResult> fast = ex.submit(() -> b.take());
            Assertions.assertTrue(fast.get(2, TimeUnit.SECONDS).success(), "fast limiter was blocked by the slow one");
            Assertions.assertTrue((System.nanoTime() - t0) / 1_000_000 < 1500);
            release.countDown();
            slowTake.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            ex.shutdownNow();
        }
    }

    // ---- circuit breaker ----

    @Test
    public void breakerCallsRunConcurrently() throws Exception {
        NCircuitBreakerCall<String> cb = NCircuitBreakerCallFactory.ofMem().of("cb-conc-" + System.nanoTime(), () -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "ok";
        });
        int n = 4;
        ExecutorService ex = Executors.newFixedThreadPool(n);
        try {
            long t0 = System.nanoTime();
            List<Future<String>> fs = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                fs.add(ex.submit(cb::call));
            }
            for (Future<String> f : fs) {
                Assertions.assertEquals("ok", f.get(5, TimeUnit.SECONDS));
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            Assertions.assertTrue(ms < 900, "4 calls of 300 ms took " + ms + " ms: the breaker serialised them");
        } finally {
            ex.shutdownNow();
        }
    }

    @Test
    public void freshBreakerIsClosed() {
        NCircuitBreakerCall<String> cb = NCircuitBreakerCallFactory.ofMem().of("cb-fresh-" + System.nanoTime(), () -> "ok");
        cb.successRetryPeriod(i -> NDuration.ofSeconds(5)); // would sleep 5 s if the breaker started half-open
        long t0 = System.nanoTime();
        Assertions.assertEquals("ok", cb.call());
        Assertions.assertTrue((System.nanoTime() - t0) / 1_000_000 < 2000);
    }

    @Test
    public void breakerOpensAfterFailures() {
        AtomicInteger calls = new AtomicInteger();
        NCircuitBreakerCall<String> cb = NCircuitBreakerCallFactory.ofMem().of("cb-open-" + System.nanoTime(), () -> {
            calls.incrementAndGet();
            throw new IllegalArgumentException("down");
        });
        cb.failureThreshold(3);
        cb.failureRetryPeriod(i -> NDuration.ofSeconds(30));
        for (int i = 0; i < 3; i++) {
            Assertions.assertThrows(IllegalArgumentException.class, cb::call);
        }
        Assertions.assertThrows(IllegalStateException.class, cb::call, "open: rejected without calling");
        Assertions.assertEquals(3, calls.get());
    }

    // ---- bulkhead ----

    @Test
    public void bulkheadPermitExpiryIsPersisted() {
        NBulkheadCallFactory f = NBulkheadCallFactory.ofMem();
        String id = "bh-" + System.nanoTime();
        NBulkheadCall<String> b = f.bulkheadCall(id, () -> "x");
        b.permitExpiry(NDuration.ofSeconds(42));
        Assertions.assertEquals(42_000L, f.store().load(id).permitExpiry().toMillis());
    }

    @Test
    public void storeBulkheadSharesPermitsAndReleaseIsIdempotent() {
        NBulkheadCallStore store = NBulkheadCallFactory.ofMem().store();
        NBulkheadCallStore shared = new net.thevpc.nuts.runtime.standalone.concurrent.NBulkheadCallStoreMemory();
        NBulkheadCallBackend nodeA = new net.thevpc.nuts.runtime.standalone.concurrent.NBulkheadCallBackendAsStore(shared);
        NBulkheadCallBackend nodeB = new net.thevpc.nuts.runtime.standalone.concurrent.NBulkheadCallBackendAsStore(shared);
        String id = "bh-store-" + System.nanoTime();
        NBulkheadCallBackend.NBulkheadPermit p = nodeA.tryAcquire(id, 1).get();
        Assertions.assertTrue(nodeB.tryAcquire(id, 1).isEmpty(), "the other node sees the held permit");
        Assertions.assertEquals(1, nodeB.getMetrics(id).activeCalls());
        nodeA.release(p);
        nodeA.release(p); // a double release must not inflate the limit
        NBulkheadCallBackend.NBulkheadPermit q = nodeB.tryAcquire(id, 1).get();
        Assertions.assertTrue(nodeA.tryAcquire(id, 1).isEmpty(), "limit is still 1 after a double release");
        nodeB.release(q);
        Assertions.assertEquals(0, nodeA.getMetrics(id).activeCalls());
    }

    @Test
    public void storeBulkheadWaitsForARelease() throws Exception {
        NBulkheadCallStore shared = new net.thevpc.nuts.runtime.standalone.concurrent.NBulkheadCallStoreMemory();
        NBulkheadCallBackend a = new net.thevpc.nuts.runtime.standalone.concurrent.NBulkheadCallBackendAsStore(shared);
        NBulkheadCallBackend b = new net.thevpc.nuts.runtime.standalone.concurrent.NBulkheadCallBackendAsStore(shared);
        NBulkheadCallBackend.NBulkheadPermit p = a.tryAcquire("w", 1).get();
        ScheduledExecutorService ses = Executors.newSingleThreadScheduledExecutor();
        try {
            ses.schedule(() -> a.release(p), 200, TimeUnit.MILLISECONDS);
            long t0 = System.nanoTime();
            Assertions.assertTrue(b.tryAcquire("w", 1, NDuration.ofSeconds(5)).isPresent());
            long ms = (System.nanoTime() - t0) / 1_000_000;
            Assertions.assertTrue(ms >= 150 && ms < 2000, "waited " + ms);
            Assertions.assertTrue(b.tryAcquire("w", 1, NDuration.ofMillis(100)).isEmpty(), "times out when full");
        } finally {
            ses.shutdownNow();
        }
    }

    // ---- store lock ----

    @Test
    public void lockStaysUsableWhenTheStoreFailsToRelease() {
        final NLockStoreMemory mem = new NLockStoreMemory();
        final AtomicInteger failures = new AtomicInteger(1);
        NLockStore flaky = new NLockStore() {
            public NLockModel load(String id) {
                return mem.load(id);
            }

            public boolean tryAcquire(String id, String owner, NDuration lease) {
                return mem.tryAcquire(id, owner, lease);
            }

            public boolean renew(String id, String owner, NDuration lease) {
                return mem.renew(id, owner, lease);
            }

            public boolean release(String id, String owner) {
                if (failures.getAndDecrement() > 0) {
                    throw new IllegalStateException("db down");
                }
                return mem.release(id, owner);
            }

            public boolean delete(String id) {
                return mem.delete(id);
            }
        };
        NStoreNLock lock = new NStoreNLock(flaky, "flaky-lock", "o1", NDuration.ofMillis(200), null, NDuration.ofMillis(10), false);
        Assertions.assertTrue(lock.tryLock());
        Assertions.assertThrows(IllegalStateException.class, lock::unlock);
        Assertions.assertFalse(lock.isHeldByCurrentThread());
        // the lease runs out by itself; the instance must not be wedged by the failed release
        long end = System.currentTimeMillis() + 2000;
        boolean again = false;
        while (System.currentTimeMillis() < end && !(again = lock.tryLock())) {
            sleep(20);
        }
        Assertions.assertTrue(again, "the lock instance never became usable again");
        lock.unlock();
    }

    @Test
    public void autoRenewKeepsALongCriticalSection() {
        NLockStoreMemory store = new NLockStoreMemory();
        NStoreNLock renewing = new NStoreNLock(store, "renew", "o1", NDuration.ofMillis(300), null, NDuration.ofMillis(10), true);
        NStoreNLock other = new NStoreNLock(store, "renew", "o2", NDuration.ofMillis(300), null, NDuration.ofMillis(10), false);
        Assertions.assertTrue(renewing.tryLock());
        try {
            sleep(1000); // > 3 leases
            Assertions.assertFalse(other.tryLock(), "the lease was not renewed");
        } finally {
            renewing.unlock();
        }
        Assertions.assertTrue(other.tryLock(), "released lock is free");
        other.unlock();
    }

    @Test
    public void withoutAutoRenewTheLeaseExpires() {
        NLockStoreMemory store = new NLockStoreMemory();
        NStoreNLock a = new NStoreNLock(store, "noren", "o1", NDuration.ofMillis(200), null, NDuration.ofMillis(10), false);
        NStoreNLock b = new NStoreNLock(store, "noren", "o2", NDuration.ofMillis(200), null, NDuration.ofMillis(10), false);
        Assertions.assertTrue(a.tryLock());
        sleep(450);
        Assertions.assertTrue(b.tryLock(), "documented behaviour: a lease that is not renewed expires");
        b.unlock();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
