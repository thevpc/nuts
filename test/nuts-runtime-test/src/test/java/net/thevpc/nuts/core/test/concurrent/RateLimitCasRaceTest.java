package net.thevpc.nuts.core.test.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.time.NDuration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Two "nodes" (two independent factories, each with its own JVM-local lock object)
 * share the same backing store. The rate limit must hold across both.
 */
public class RateLimitCasRaceTest {

    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    /**
     * Simulates one node's connection to a shared backend: a distinct object (so
     * {@code synchronized(store)} in the impl is node-local, as with two JDBC stores)
     * with a small round-trip latency on load.
     */
    static class NodeStore implements NRateLimitValueStore {
        private final NRateLimitValueStore shared;

        NodeStore(NRateLimitValueStore shared) {
            this.shared = shared;
        }

        @Override
        public NRateLimitValueModel load(String id) {
            NRateLimitValueModel m = shared.load(id);
            pause();
            return m == null ? null : m.copy();
        }

        @Override
        public void save(NRateLimitValueModel model) {
            shared.save(model);
        }

        @Override
        public boolean compareAndSave(NRateLimitValueModel next, long expectedVersion) {
            // before the fix this method did not exist (the measured run used save + return true)
            return shared.compareAndSave(next, expectedVersion);
        }

        @Override
        public boolean delete(String id) {
            return shared.delete(id);
        }

        private static void pause() {
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    static int race(NRateLimitValueStore nodeA, NRateLimitValueStore nodeB, String id, int k, int n) throws Exception {
        NRateLimitValueFactory fA = NRateLimitValueFactory.of(nodeA);
        NRateLimitValueFactory fB = NRateLimitValueFactory.of(nodeB);
        NRateLimitValue a = fA.ofBuilder(id).withLimit(k, NDuration.ofHours(1)).build();
        NRateLimitValue b = fB.ofBuilder(id).withLimit(k, NDuration.ofHours(1)).build();
        ExecutorService ex = Executors.newFixedThreadPool(16);
        AtomicInteger ok = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> all = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            NRateLimitValue v = (i % 2 == 0) ? a : b;
            all.add(ex.submit(() -> {
                start.await();
                if (v.take().success()) {
                    ok.incrementAndGet();
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : all) {
            f.get(60, TimeUnit.SECONDS);
        }
        ex.shutdown();
        return ok.get();
    }

    @Test
    public void twoNodesSharingMemoryStoreNeverExceedLimit() throws Exception {
        NRateLimitValueStore shared = NRateLimitValueFactory.ofMem().store();
        int k = 10;
        int n = 400;
        int ok = race(new NodeStore(shared), new NodeStore(shared), "race-mem-" + System.nanoTime(), k, n);
        System.out.println("[RateLimitCasRaceTest] memory K=" + k + " N=" + n + " successes=" + ok);
        Assertions.assertTrue(ok <= k, "two nodes consumed more than the limit: " + ok + " > " + k);
        Assertions.assertTrue(ok >= k / 2, "too few successes (excessive fail-closed): " + ok);
    }
}
