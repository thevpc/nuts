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
 * compareAndSave contract on the in-memory reference store, plus fail-closed and retryAfter.
 */
public class RateLimitCasTest {

    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    static NRateLimitValueModel model(String id) {
        return new NRateLimitValueModel(id, System.currentTimeMillis(), new NRateLimitRuleModel[]{
                new NRateLimitRuleModel("r", "bucket", 5, 1000, 5, 0, new byte[0])
        });
    }

    @Test
    public void versionIncrementsAndStaleIsRejected() {
        NRateLimitValueStore store = NRateLimitValueFactory.ofMem().store();
        String id = "cas-" + System.nanoTime();
        Assertions.assertNull(store.load(id));
        Assertions.assertFalse(store.compareAndSave(model(id), 1), "missing row has version 0");
        Assertions.assertTrue(store.compareAndSave(model(id), 0), "expected 0 creates");
        Assertions.assertEquals(1, store.load(id).version());
        Assertions.assertFalse(store.compareAndSave(model(id), 0), "second creation loses");
        Assertions.assertTrue(store.compareAndSave(model(id), 1));
        Assertions.assertEquals(2, store.load(id).version());
        Assertions.assertFalse(store.compareAndSave(model(id), 1), "stale version rejected");
        Assertions.assertEquals(2, store.load(id).version(), "rejected write left the row untouched");
        store.save(model(id));
        Assertions.assertEquals(3, store.load(id).version(), "plain save bumps the version too");
        NRateLimitValueModel loaded = store.load(id);
        loaded.version(99);
        Assertions.assertEquals(3, store.load(id).version(), "load returns a copy");
    }

    @Test
    public void creationRaceHasExactlyOneWinner() throws Exception {
        NRateLimitValueStore store = NRateLimitValueFactory.ofMem().store();
        for (int round = 0; round < 50; round++) {
            String id = "create-" + round + "-" + System.nanoTime();
            ExecutorService ex = Executors.newFixedThreadPool(8);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger winners = new AtomicInteger();
            List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                fs.add(ex.submit(() -> {
                    start.await();
                    if (store.compareAndSave(model(id), 0)) {
                        winners.incrementAndGet();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : fs) {
                f.get();
            }
            ex.shutdown();
            Assertions.assertEquals(1, winners.get(), "round " + round);
        }
    }

    @Test
    public void exhaustedRetriesFailClosed() {
        NRateLimitValueStore real = NRateLimitValueFactory.ofMem().store();
        AtomicInteger casCalls = new AtomicInteger();
        NRateLimitValueStore contended = new NRateLimitValueStore() {
            @Override
            public NRateLimitValueModel load(String id) {
                return real.load(id);
            }

            @Override
            public void save(NRateLimitValueModel model) {
                real.save(model);
            }

            @Override
            public boolean compareAndSave(NRateLimitValueModel next, long expectedVersion) {
                // the first one lets build() store the configuration, all the others conflict
                return casCalls.incrementAndGet() == 1 && real.compareAndSave(next, expectedVersion);
            }

            @Override
            public boolean delete(String id) {
                return real.delete(id);
            }
        };
        NRateLimitValue v = NRateLimitValueFactory.of(contended).ofBuilder("contended-" + System.nanoTime())
                .withLimit(100, NDuration.ofHours(1)).build();
        NRateLimitValueResult r = v.take();
        Assertions.assertFalse(r.success(), "fail closed when the CAS never lands");
        Assertions.assertEquals(1 + 10, casCalls.get(), "bounded: 10 attempts");
        Assertions.assertNull(r.retryAfter(), "contention: wait unknown");
        Assertions.assertThrows(NRateLimitExceededException.class, r::orElseError);
    }

    @Test
    public void retryAfterOnThrottledTake() {
        NRateLimitValue v = NRateLimitValueFactory.ofMem().ofBuilder("retry-after-" + System.nanoTime())
                .withLimit("per-min", 2, NDuration.ofMinutes(1))
                .build();
        Assertions.assertTrue(v.take().success());
        Assertions.assertNull(v.take().retryAfter(), "allowed: no retryAfter");
        NRateLimitValueResult r = v.take();
        Assertions.assertFalse(r.success());
        Assertions.assertNotNull(r.retryAfter());
        long ms = r.retryAfter().toMillis();
        Assertions.assertTrue(ms > 0 && ms <= 60_000, "retryAfter within the window: " + ms);
    }

    @Test
    public void thirdPartyStoreWithoutCasStillWorks() {
        NRateLimitValueStore real = NRateLimitValueFactory.ofMem().store();
        // a pre-1.2 store: only load/save/delete; relies on the default compareAndSave
        NRateLimitValueStore legacy = new NRateLimitValueStore() {
            @Override
            public NRateLimitValueModel load(String id) {
                return real.load(id);
            }

            @Override
            public void save(NRateLimitValueModel model) {
                real.save(model);
            }

            @Override
            public boolean delete(String id) {
                return real.delete(id);
            }
        };
        NRateLimitValue v = NRateLimitValueFactory.of(legacy).ofBuilder("legacy-" + System.nanoTime())
                .withLimit(3, NDuration.ofHours(1)).build();
        int ok = 0;
        for (int i = 0; i < 10; i++) {
            if (v.take().success()) {
                ok++;
            }
        }
        Assertions.assertEquals(3, ok);
    }
}
