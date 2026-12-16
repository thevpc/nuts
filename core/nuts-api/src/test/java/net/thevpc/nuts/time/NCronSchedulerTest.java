package net.thevpc.nuts.time;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class NCronSchedulerTest {

    private static final String EVERY_SECOND = "* * * * * *";

    @Test
    public void runsEverySecond() throws Exception {
        NCronMemoryStore store = new NCronMemoryStore();
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch twice = new CountDownLatch(2);
        NCronScheduler scheduler = scheduler(store);

        try {
            scheduler.schedule("tick", EVERY_SECOND, () -> {
                runs.incrementAndGet();
                twice.countDown();
            }).start();

            assertTrue(twice.await(8, TimeUnit.SECONDS), "runs=" + runs.get());
            awaitUntil(() -> store.load("tick").lastRunAt() != null
                    && "OK".equals(store.load("tick").lastResult()), 3000);
        } finally {
            scheduler.stop();
        }
    }

    @Test
    public void claimsAreExclusiveAndLostOwnersCannotFinish() {
        NCronMemoryStore store = new NCronMemoryStore();
        Instant now = Instant.now();
        store.save(new NCronSchedule().id("job").name("job")
                .expression("0 0 * * *").nextRunAt(now.minusSeconds(1)));

        List<NCronSchedule> mine = store.claimDue(now, 10, "a", now.plusSeconds(30));
        List<NCronSchedule> other = store.claimDue(now, 10, "b", now.plusSeconds(30));

        assertEquals(1, mine.size());
        assertEquals(0, other.size(), "a live lease must not be claimed twice");
        assertEquals("a", mine.get(0).owner());

        assertTrue(store.finish("job", "a", now, now.plusSeconds(60), "OK"));
        assertFalse(store.finish("job", "a", now, now.plusSeconds(60), "OK"),
                "a completed claim cannot be finished twice");
    }

    @Test
    public void runsAScheduleLoadedFromTheStore() throws Exception {
        // simulates a schedule persisted by another process (or a JDBC store)
        NCronMemoryStore store = new NCronMemoryStore();
        store.save(new NCronSchedule().id("imported").name("imported")
                .expression(EVERY_SECOND).nextRunAt(Instant.now().minusSeconds(1)));
        CountDownLatch once = new CountDownLatch(1);
        NCronScheduler scheduler = scheduler(store);

        try {
            scheduler.handler("imported", schedule -> {
                assertEquals("imported", schedule.id());
                once.countDown();
            }).start();

            assertTrue(once.await(6, TimeUnit.SECONDS));
            awaitUntil(() -> store.load("imported").lastRunAt() != null, 3000);
        } finally {
            scheduler.stop();
        }
    }

    @Test
    public void handlerFailureIsReportedButDoesNotStopTheScheduler() throws Exception {
        NCronMemoryStore store = new NCronMemoryStore();
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch twice = new CountDownLatch(2);
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        NCronScheduler scheduler = NCronScheduler.builder()
                .store(store)
                .daemon(true)
                .pollInterval(Duration.ofMillis(100))
                .errorHandler((schedule, error) -> errors.add(error))
                .build();

        try {
            scheduler.schedule("flaky", EVERY_SECOND, () -> {
                twice.countDown();
                if (runs.incrementAndGet() == 1) {
                    throw new IllegalStateException("boom");
                }
            }).start();

            assertTrue(twice.await(8, TimeUnit.SECONDS), "runs=" + runs.get());
            awaitUntil(() -> errors.size() == 1, 3000);
            assertEquals(2, runs.get(), "the second run must happen after the first failure");
            assertEquals("boom", errors.get(0).getMessage());
        } finally {
            scheduler.stop();
        }
    }

    @Test
    public void slowRunsDoNotOverlap() throws Exception {
        NCronMemoryStore store = new NCronMemoryStore();
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        CountDownLatch twice = new CountDownLatch(2);
        NCronScheduler scheduler = scheduler(store);

        try {
            scheduler.schedule("slow", EVERY_SECOND, () -> {
                int current = running.incrementAndGet();
                maxRunning.accumulateAndGet(current, Math::max);
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    running.decrementAndGet();
                }
                twice.countDown();
            }).start();

            assertTrue(twice.await(9, TimeUnit.SECONDS));
            assertEquals(1, maxRunning.get(), "a schedule must never run concurrently with itself");
        } finally {
            scheduler.stop();
        }
    }

    @Test
    public void cancelRemovesTheSchedule() throws Exception {
        NCronMemoryStore store = new NCronMemoryStore();
        CountDownLatch once = new CountDownLatch(1);
        NCronScheduler scheduler = scheduler(store);

        try {
            scheduler.schedule("temp", EVERY_SECOND, once::countDown).start();
            assertTrue(once.await(6, TimeUnit.SECONDS));

            assertTrue(scheduler.cancel("temp"));
            assertNull(store.load("temp"));
            assertFalse(scheduler.cancel("temp"));
        } finally {
            scheduler.stop();
        }
    }

    @Test
    public void invalidExpressionsAreRejected() {
        NCronScheduler scheduler = NCronScheduler.builder().daemon(true).build();
        try {
            assertThrows(IllegalArgumentException.class,
                    () -> scheduler.schedule("bad", "not a cron", () -> {
                    }));
            assertThrows(IllegalArgumentException.class,
                    () -> scheduler.schedule("bad", "60 * * * *", () -> {
                    }));
            assertThrows(IllegalArgumentException.class,
                    () -> scheduler.schedule("", EVERY_SECOND, () -> {
                    }));
        } finally {
            scheduler.stop();
        }
    }

    @Test
    public void stopIsIdempotent() {
        NCronScheduler scheduler = NCronScheduler.builder().daemon(true).build();
        scheduler.start().start().stop().stop();
        assertFalse(scheduler.isStarted());
    }

    private static void awaitUntil(java.util.function.BooleanSupplier condition, long timeoutMillis)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(25);
        }
        org.junit.jupiter.api.Assertions.fail("condition not met within " + timeoutMillis + "ms");
    }

    private static NCronScheduler scheduler(NCronMemoryStore store) {
        return NCronScheduler.builder()
                .store(store)
                .daemon(true)
                .pollInterval(Duration.ofMillis(100))
                .build();
    }
}
