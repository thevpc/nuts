package net.thevpc.nuts.core.test.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.time.NDuration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

public class AttemptGuardTest {

    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    /** test clock moved by hand */
    public static class FakeClock extends Clock {
        private final AtomicLong millis;

        public FakeClock(long start) {
            this.millis = new AtomicLong(start);
        }

        public void advance(NDuration d) {
            millis.addAndGet(d.toMillis());
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }

        @Override
        public long millis() {
            return millis.get();
        }
    }

    /** a distinct "node connection" to a shared store, with a little latency to widen races */
    static class NodeStore implements NAttemptGuardStore {
        private final NAttemptGuardStore shared;

        NodeStore(NAttemptGuardStore shared) {
            this.shared = shared;
        }

        @Override
        public NAttemptGuardModel load(String id) {
            NAttemptGuardModel m = shared.load(id);
            try {
                Thread.sleep(0, 200_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return m;
        }

        @Override
        public boolean compareAndSave(NAttemptGuardModel next, long expectedVersion) {
            return shared.compareAndSave(next, expectedVersion);
        }

        @Override
        public boolean delete(String id) {
            return shared.delete(id);
        }
    }

    static String uid(String p) {
        return p + "-" + System.nanoTime();
    }

    static NAttemptGuard guard(NAttemptGuardFactory f, String id, FakeClock clock) {
        return f.ofBuilder(id)
                .maxFailures(3)
                .baseLock(NDuration.ofSeconds(30))
                .multiplier(2)
                .maxLock(NDuration.ofSeconds(100))
                .clock(clock)
                .build();
    }

    @Test
    public void backoffSequenceAndCap() {
        FakeClock clock = new FakeClock(1_000_000);
        NAttemptGuard g = guard(NAttemptGuardFactory.ofMem(), uid("seq"), clock);
        long[] expected = {30_000, 60_000, 100_000 /* 120s capped */, 100_000};
        for (int lock = 0; lock < expected.length; lock++) {
            NAttemptGuardState s = null;
            for (int i = 0; i < 3; i++) {
                Assertions.assertFalse(g.check().locked(), "lock " + lock + " attempt " + i);
                s = g.recordFailure();
            }
            Assertions.assertTrue(s.locked());
            Assertions.assertEquals(lock + 1, s.level());
            Assertions.assertEquals(expected[lock], s.retryAfter().toMillis(), "lock #" + (lock + 1));
            Assertions.assertEquals(Instant.ofEpochMilli(clock.millis() + expected[lock]), s.lockedUntil());
            clock.advance(NDuration.ofMillis(expected[lock] - 1));
            Assertions.assertTrue(g.check().locked());
            Assertions.assertEquals(1, g.check().retryAfter().toMillis());
            clock.advance(NDuration.ofMillis(1));
            NAttemptGuardState after = g.check();
            Assertions.assertFalse(after.locked());
            Assertions.assertNull(after.retryAfter());
            Assertions.assertNull(after.lockedUntil());
            Assertions.assertEquals(0, after.failures());
            Assertions.assertEquals(lock + 1, after.level());
        }
    }

    @Test
    public void failuresWhileLockedDoNotExtendNorEscalate() {
        FakeClock clock = new FakeClock(5_000_000);
        NAttemptGuard g = guard(NAttemptGuardFactory.ofMem(), uid("hammer"), clock);
        for (int i = 0; i < 3; i++) {
            g.recordFailure();
        }
        Instant until = g.check().lockedUntil();
        for (int i = 0; i < 1000; i++) {
            clock.advance(NDuration.ofMillis(10));
            NAttemptGuardState s = g.recordFailure();
            Assertions.assertTrue(s.locked());
            Assertions.assertEquals(until, s.lockedUntil(), "lock must not be extended");
            Assertions.assertEquals(1, s.level(), "lock must not escalate");
            Assertions.assertEquals(3, s.failures(), "failures while locked are not counted");
        }
        clock.advance(NDuration.ofSeconds(30));
        Assertions.assertFalse(g.check().locked(), "victim is unlocked on schedule despite hammering");
    }

    @Test
    public void successResets() {
        FakeClock clock = new FakeClock(0);
        NAttemptGuard g = guard(NAttemptGuardFactory.ofMem(), uid("ok"), clock);
        g.recordFailure();
        g.recordFailure();
        Assertions.assertEquals(2, g.check().failures());
        NAttemptGuardState s = g.recordSuccess();
        Assertions.assertEquals(0, s.failures());
        // escalate once, then success clears level too
        for (int i = 0; i < 3; i++) {
            g.recordFailure();
        }
        Assertions.assertEquals(1, g.check().level());
        clock.advance(NDuration.ofSeconds(30));
        g.recordSuccess();
        Assertions.assertEquals(0, g.check().level());
        for (int i = 0; i < 3; i++) {
            g.recordFailure();
        }
        Assertions.assertEquals(30_000, g.check().retryAfter().toMillis(), "back to the base lock after a success");
        g.reset();
        Assertions.assertFalse(g.check().locked(), "reset clears an active lock");
    }

    @Test
    public void failureWindowForgets() {
        FakeClock clock = new FakeClock(1_000_000);
        NAttemptGuard g = NAttemptGuardFactory.ofMem().ofBuilder(uid("window"))
                .maxFailures(3).baseLock(NDuration.ofSeconds(30)).maxLock(NDuration.ofHours(1))
                .failureWindow(NDuration.ofMinutes(10)).clock(clock).build();
        g.recordFailure();
        g.recordFailure();
        clock.advance(NDuration.ofMinutes(10));
        Assertions.assertEquals(0, g.check().failures(), "failures older than the window are forgotten");
        Assertions.assertFalse(g.recordFailure().locked());
        // escalate to level 2, then a quiet window (counted from the end of the lock) decays the level
        for (int i = 0; i < 2; i++) {
            g.recordFailure();
        }
        Assertions.assertEquals(1, g.check().level());
        clock.advance(NDuration.ofSeconds(30));
        for (int i = 0; i < 3; i++) {
            g.recordFailure();
        }
        Assertions.assertEquals(2, g.check().level());
        Assertions.assertEquals(60_000, g.check().retryAfter().toMillis());
        clock.advance(NDuration.ofSeconds(60));
        clock.advance(NDuration.ofMinutes(9));
        Assertions.assertEquals(2, g.check().level(), "window not yet elapsed since the lock ended");
        clock.advance(NDuration.ofMinutes(1));
        Assertions.assertEquals(0, g.check().level(), "level decays after a quiet window");
    }

    @Test
    public void stateSurvivesNewGuardInstances() {
        FakeClock clock = new FakeClock(0);
        NAttemptGuardStore store = NAttemptGuardFactory.ofMem().store();
        String id = uid("persist");
        guard(NAttemptGuardFactory.of(store), id, clock).recordFailure();
        guard(NAttemptGuardFactory.of(store), id, clock).recordFailure();
        NAttemptGuard g3 = guard(NAttemptGuardFactory.of(store), id, clock);
        Assertions.assertEquals(2, g3.check().failures());
        g3.close();
        Assertions.assertEquals(2, guard(NAttemptGuardFactory.of(store), id, clock).check().failures(), "close() keeps the state");
    }

    @Test
    public void twoNodesNoLostFailures() throws Exception {
        NAttemptGuardStore shared = NAttemptGuardFactory.ofMem().store();
        Assertions.assertEquals(100, twoNodes(shared, 200, 50).failures(), "every failure recorded");
        NAttemptGuardState locked = twoNodes(shared, 60, 50);
        Assertions.assertTrue(locked.locked());
        Assertions.assertEquals(60, locked.failures(), "exactly maxFailures landed before the lock");
        Assertions.assertEquals(1, locked.level());
    }

    /** 2 nodes x perNode concurrent recordFailure on one id; returns the final state */
    static NAttemptGuardState twoNodes(NAttemptGuardStore shared, int maxFailures, int perNode) throws Exception {
        FakeClock clock = new FakeClock(10_000_000);
        String id = uid("nodes");
        NAttemptGuard[] nodes = {
                NAttemptGuardFactory.of(new NodeStore(shared)).ofBuilder(id).maxFailures(maxFailures).clock(clock).build(),
                NAttemptGuardFactory.of(new NodeStore(shared)).ofBuilder(id).maxFailures(maxFailures).clock(clock).build()
        };
        ExecutorService ex = Executors.newFixedThreadPool(2 * perNode);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> all = new ArrayList<>();
        for (int i = 0; i < 2 * perNode; i++) {
            NAttemptGuard g = nodes[i % 2];
            all.add(ex.submit(() -> {
                start.await();
                g.recordFailure();
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : all) {
            f.get(60, TimeUnit.SECONDS);
        }
        ex.shutdown();
        return nodes[0].check();
    }

    @Test
    public void exhaustedCasFailsClosed() {
        NAttemptGuardStore alwaysConflict = new NAttemptGuardStore() {
            @Override
            public NAttemptGuardModel load(String id) {
                return null;
            }

            @Override
            public boolean compareAndSave(NAttemptGuardModel next, long expectedVersion) {
                return false;
            }

            @Override
            public boolean delete(String id) {
                return false;
            }
        };
        FakeClock clock = new FakeClock(0);
        NAttemptGuardState s = guard(NAttemptGuardFactory.of(alwaysConflict), uid("contended"), clock).recordFailure();
        Assertions.assertTrue(s.locked(), "a failure that cannot be recorded reports locked");
        Assertions.assertEquals(30_000, s.retryAfter().toMillis());
    }

    @Test
    public void invalidConfigRejected() {
        NAttemptGuardFactory f = NAttemptGuardFactory.ofMem();
        Assertions.assertThrows(RuntimeException.class, () -> f.ofBuilder("x").maxFailures(0).build());
        Assertions.assertThrows(RuntimeException.class, () -> f.ofBuilder("x").multiplier(0.5).build());
        Assertions.assertThrows(RuntimeException.class, () -> f.ofBuilder("x").baseLock(NDuration.ofSeconds(10)).maxLock(NDuration.ofSeconds(5)).build());
        Assertions.assertThrows(RuntimeException.class, () -> f.ofBuilder("").build());
        Assertions.assertSame(NAttemptGuardFactory.ofMem(), NAttemptGuardFactory.of(), "default factory is the memory one");
    }
}
