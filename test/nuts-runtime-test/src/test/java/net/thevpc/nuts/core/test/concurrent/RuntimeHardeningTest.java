package net.thevpc.nuts.core.test.concurrent;

import net.thevpc.nuts.concurrent.NCachedValue;
import net.thevpc.nuts.core.NRepositorySpec;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.runtime.standalone.repository.DefaultNRepositoryDB;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Concurrency regressions in the runtime itself (workspace properties, repository database, cached values).
 */
public class RuntimeHardeningTest {

    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    @Test
    public void cachedValueNeverShowsAnInvalidationInProgress() throws Exception {
        // an unboxing NPE on NCachedValue<Boolean> (a repository's accessibility) was possible while another
        // thread invalidated and recomputed the value
        NCachedValue<Boolean> cv = NCachedValue.of(() -> Boolean.TRUE);
        Assertions.assertTrue(cv.get());
        AtomicBoolean stop = new AtomicBoolean();
        AtomicInteger nulls = new AtomicInteger();
        ExecutorService ex = Executors.newFixedThreadPool(9);
        try {
            List<Future<?>> readers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                readers.add(ex.submit(() -> {
                    for (int n = 0; n < 200_000; n++) {
                        if (cv.get() == null) {
                            nulls.incrementAndGet();
                        }
                    }
                }));
            }
            Future<?> invalidator = ex.submit(() -> {
                while (!stop.get()) {
                    cv.invalidate();
                    Thread.yield();
                }
            });
            for (Future<?> f : readers) {
                f.get(60, TimeUnit.SECONDS);
            }
            stop.set(true);
            invalidator.get(5, TimeUnit.SECONDS);
        } finally {
            stop.set(true);
            ex.shutdownNow();
        }
        Assertions.assertEquals(0, nulls.get(), "a reader saw a half-published state");
    }

    @Test
    public void cachedValueComputesOnceUnderContention() throws Exception {
        AtomicInteger computations = new AtomicInteger();
        NCachedValue<Integer> cv = NCachedValue.of(() -> {
            computations.incrementAndGet();
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return 7;
        });
        ExecutorService ex = Executors.newFixedThreadPool(16);
        try {
            List<Future<Integer>> fs = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                fs.add(ex.submit(cv::get));
            }
            for (Future<Integer> f : fs) {
                Assertions.assertEquals(7, f.get(10, TimeUnit.SECONDS));
            }
        } finally {
            ex.shutdownNow();
        }
        Assertions.assertEquals(1, computations.get());
    }

    @Test
    public void workspacePropertyComputationsDoNotBlockEachOther() throws Exception {
        final NWorkspace ws = NWorkspace.of();
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService ex = Executors.newFixedThreadPool(2);
        try {
            Future<Object> slow = ex.submit(() -> ws.getOrComputeProperty("hardening::slow", () -> {
                inside.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "slow";
            }));
            Assertions.assertTrue(inside.await(5, TimeUnit.SECONDS));
            long t0 = System.nanoTime();
            Future<Object> fast = ex.submit(() -> ws.getOrComputeProperty("hardening::fast", () -> "fast"));
            Assertions.assertEquals("fast", fast.get(3, TimeUnit.SECONDS), "an unrelated property waited for a slow one");
            Assertions.assertTrue((System.nanoTime() - t0) / 1_000_000 < 2000);
            release.countDown();
            Assertions.assertEquals("slow", slow.get(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            ex.shutdownNow();
        }
    }

    @Test
    public void workspacePropertyIsComputedOnceForTheSameKey() throws Exception {
        final NWorkspace ws = NWorkspace.of();
        AtomicInteger computations = new AtomicInteger();
        ExecutorService ex = Executors.newFixedThreadPool(16);
        try {
            List<Future<Object>> fs = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                fs.add(ex.submit(() -> ws.getOrComputeProperty("hardening::once", () -> {
                    computations.incrementAndGet();
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return new Object();
                })));
            }
            Object first = fs.get(0).get(10, TimeUnit.SECONDS);
            for (Future<Object> f : fs) {
                Assertions.assertSame(first, f.get(10, TimeUnit.SECONDS));
            }
        } finally {
            ex.shutdownNow();
        }
        Assertions.assertEquals(1, computations.get());
    }

    @Test
    public void repositoryDatabaseNeverAnswersFromAHalfBuiltIndex() throws Exception {
        DefaultNRepositoryDB db = NWorkspaceExt.of().getRepositoryModel().getDB();
        List<NRepositorySpec> templates = NWorkspaceExt.of().getConfigModel().getTemplateRepositoryDefinitions();
        Assertions.assertFalse(templates.isEmpty());
        String name = templates.get(0).name();
        Assertions.assertTrue(db.getDefinitionByName(name).isPresent());
        AtomicBoolean stop = new AtomicBoolean();
        AtomicInteger missing = new AtomicInteger();
        ExecutorService ex = Executors.newFixedThreadPool(5);
        try {
            List<Future<?>> readers = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                readers.add(ex.submit(() -> {
                    for (int n = 0; n < 20_000; n++) {
                        if (!db.getDefinitionByName(name).isPresent()) {
                            missing.incrementAndGet();
                        }
                    }
                }));
            }
            Future<?> invalidator = ex.submit(() -> {
                while (!stop.get()) {
                    db.invalidate();
                    Thread.yield();
                }
            });
            for (Future<?> f : readers) {
                f.get(60, TimeUnit.SECONDS);
            }
            stop.set(true);
            invalidator.get(5, TimeUnit.SECONDS);
        } finally {
            stop.set(true);
            ex.shutdownNow();
        }
        Assertions.assertEquals(0, missing.get(), "a lookup ran while the index was being rebuilt");
    }
}
