package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NWorkBalancerStrategy;
import net.thevpc.nuts.concurrent.NWorkBalancerStrategyContext;
import net.thevpc.nuts.concurrent.NWorkBalancerStrategyEvent;
import net.thevpc.nuts.concurrent.NWorkBalancerWorker;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

class RoundRobin implements NWorkBalancerStrategy {
    // random start: nodes that all begin at 0 would send their first burst to the same worker
    private final AtomicInteger counter = new AtomicInteger(new java.util.Random().nextInt(1 << 16));

    @Override
    public void onStartCall(NWorkBalancerStrategyEvent event) {

    }

    @Override
    public void onEndCall(NWorkBalancerStrategyEvent event) {

    }

    @Override
    public String selectWorker(NWorkBalancerStrategyContext context) {
        List<NWorkBalancerWorker> workers = context.workers();
        if (workers.isEmpty()) {
            throw new IllegalStateException("No workers available for load balancing");
        }

        // compute total weight
        float totalWeight = 0f;
        for (NWorkBalancerWorker w : workers) {
            totalWeight += Math.max(0, w.weight()); // negative = 0
        }

        // fallback: all weights 0 -> default round robin
        if (totalWeight <= 0) {
            int index = Math.floorMod(counter.getAndIncrement(), workers.size());
            return workers.get(index).name();
        }

        // select worker based on weighted position
        float position = (counter.getAndIncrement() & 0x7fffffff) % totalWeight;
        float cumulative = 0f;
        for (NWorkBalancerWorker w : workers) {
            cumulative += Math.max(0, w.weight());
            if (position < cumulative) {
                return w.name();
            }
        }

        // should never reach here
        return workers.get(workers.size() - 1).name();
    }
}
