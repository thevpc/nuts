package net.thevpc.nuts.core.test.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.runtime.standalone.concurrent.NWorkBalancerStoreMemory;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.*;

/**
 * Work balancer: load-aware strategies and cluster mode (load shared through the store).
 */
public class WorkBalancerClusterTest {

    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    private static NWorkBalancer<String> balancer(NWorkBalancerStore store, String id, NWorkBalancerDefaultStrategy strategy, boolean cluster) {
        NWorkBalancerBuilder<String> b = NWorkBalancerFactory.of(store).<String>ofBuilder(id);
        b.addWorker("w1").withWeight(1).addWorker("w2").withWeight(1);
        b.strategy(strategy);
        if (cluster) {
            b.cluster(true).setOption("cluster.heartbeat-ms", NElement.ofInt(100));
        }
        return b.build();
    }

    /**
     * runs a job that blocks until released; returns the worker it was given
     */
    private static String hold(NWorkBalancer<String> b, CountDownLatch release, ExecutorService ex) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        String[] worker = new String[1];
        ex.submit(() -> b.of("hold", ctx -> {
            worker[0] = ctx.workerName();
            entered.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "x";
        }).call());
        Assertions.assertTrue(entered.await(5, TimeUnit.SECONDS));
        return worker[0];
    }

    private static void waitUntil(java.util.function.BooleanSupplier c, String what) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            if (c.getAsBoolean()) {
                return;
            }
            Thread.sleep(20);
        }
        Assertions.fail("timeout waiting for " + what);
    }

    @Test
    public void leastLoadUsesActiveJobsWhenNoProviderReportsALoad() throws Exception {
        // without a host-metrics provider every worker read load 0, so "least load" was a round robin
        NWorkBalancer<String> b = balancer(new NWorkBalancerStoreMemory(), "ll-" + System.nanoTime(), NWorkBalancerDefaultStrategy.LEAST_LOAD, false);
        ExecutorService ex = Executors.newCachedThreadPool();
        CountDownLatch release = new CountDownLatch(1);
        try {
            String busy = hold(b, release, ex);
            for (int i = 0; i < 6; i++) {
                String w = b.of("probe", ctx -> ctx.workerName()).call();
                Assertions.assertNotEquals(busy, w, "the idle worker must win while the other one is busy");
            }
        } finally {
            release.countDown();
            ex.shutdownNow();
        }
    }

    @Test
    public void clusterModeSharesTheLoadOfOtherNodes() throws Exception {
        NWorkBalancerStore store = new NWorkBalancerStoreMemory();
        String id = "cl-" + System.nanoTime();
        NWorkBalancer<String> a = balancer(store, id, NWorkBalancerDefaultStrategy.LEAST_LOAD, true);
        NWorkBalancer<String> b = balancer(store, id, NWorkBalancerDefaultStrategy.LEAST_LOAD, true);
        ExecutorService ex = Executors.newCachedThreadPool();
        CountDownLatch release = new CountDownLatch(1);
        try {
            String busy = hold(a, release, ex);
            String idle = busy.equals("w1") ? "w2" : "w1";
            waitUntil(() -> b.getWorkerLoad(busy).get().clusterActiveJobsCount() == 1, "node B to see node A's job");
            Assertions.assertEquals(0, b.getWorkerLoad(busy).get().activeJobsCount(), "B runs nothing itself");
            for (int i = 0; i < 6; i++) {
                Assertions.assertEquals(idle, b.of("probe", ctx -> ctx.workerName()).call(), "B must avoid the worker A keeps busy");
            }
            release.countDown();
            waitUntil(() -> b.getWorkerLoad(busy).get().clusterActiveJobsCount() == 0, "node B to see the job end");
        } finally {
            release.countDown();
            ex.shutdownNow();
            a.close();
            b.close();
        }
    }

    @Test
    public void closeRemovesTheNodeAndStaleEntriesAreIgnored() throws Exception {
        NWorkBalancerStore store = new NWorkBalancerStoreMemory();
        String id = "cc-" + System.nanoTime();
        NWorkBalancer<String> a = balancer(store, id, NWorkBalancerDefaultStrategy.LEAST_LOAD, true);
        NWorkBalancer<String> b = balancer(store, id, NWorkBalancerDefaultStrategy.LEAST_LOAD, true);
        ExecutorService ex = Executors.newCachedThreadPool();
        CountDownLatch release = new CountDownLatch(1);
        try {
            String busy = hold(a, release, ex);
            waitUntil(() -> b.getWorkerLoad(busy).get().clusterActiveJobsCount() == 1, "B to see A");
            a.close(); // the node leaves while its job is still running
            waitUntil(() -> b.getWorkerLoad(busy).get().clusterActiveJobsCount() == 0, "B to forget A");
            // a ghost that stopped heartbeating long ago must not weigh on the worker
            NWorkBalancerModel row = store.load(id);
            String ghost = "ghost,w1,9,9,0,0,0,1";
            store.save(row.nodes(row.nodes() == null ? ghost : row.nodes() + ";" + ghost));
            Thread.sleep(300);
            Assertions.assertEquals(0, b.getWorkerLoad("w1").get().clusterActiveJobsCount(), "stale entry ignored");
        } finally {
            release.countDown();
            ex.shutdownNow();
            b.close();
        }
    }

    @Test
    public void sharedVariablesAreSharedBetweenNodes() throws Exception {
        NWorkBalancerStore store = new NWorkBalancerStoreMemory();
        String id = "cv-" + System.nanoTime();
        NWorkBalancerStrategy once = new NWorkBalancerStrategy() {
            public String selectWorker(NWorkBalancerStrategyContext c) {
                if (c.getSharedVar("seen").isPresent()) {
                    return "w2";
                }
                c.setSharedVar("seen", NElement.ofString("yes"));
                return "w1";
            }
        };
        NWorkBalancerFactory f = NWorkBalancerFactory.of(store).defineStrategy("once", once);
        NWorkBalancer<String> a = f.<String>ofBuilder(id).addWorker("w1").addWorker("w2").then().strategy("once").cluster(true)
                .setOption("cluster.heartbeat-ms", NElement.ofInt(100)).build();
        NWorkBalancer<String> b = f.<String>ofBuilder(id).addWorker("w1").addWorker("w2").then().strategy("once").cluster(true)
                .setOption("cluster.heartbeat-ms", NElement.ofInt(100)).build();
        try {
            Assertions.assertEquals("w1", a.of("j", ctx -> ctx.workerName()).call());
            // B reads the variable from the store as soon as its next heartbeat has refreshed its view
            waitUntil(() -> {
                String w = b.of("j", ctx -> ctx.workerName()).call();
                return "w2".equals(w);
            }, "B to see A's shared variable");
        } finally {
            a.close();
            b.close();
        }
    }

    @Test
    public void roundRobinStillSpreadsAndNeverGoesNegative() {
        NWorkBalancer<String> b = balancer(new NWorkBalancerStoreMemory(), "rr-" + System.nanoTime(), NWorkBalancerDefaultStrategy.ROUND_ROBIN, false);
        Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < 20; i++) {
            seen.add(b.of("j", ctx -> ctx.workerName()).call());
        }
        Assertions.assertEquals(2, seen.size());
    }
}
