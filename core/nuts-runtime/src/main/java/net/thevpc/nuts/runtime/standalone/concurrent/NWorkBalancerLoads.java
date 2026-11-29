package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NWorkBalancerHostLoadMetrics;
import net.thevpc.nuts.concurrent.NWorkBalancerWorkerLoad;

/**
 * The one definition of "how loaded is this worker" shared by the load-aware strategies: the load factor a
 * host-metrics provider reports when it reports one (> 0), otherwise the number of jobs running on the worker,
 * fleet-wide in cluster mode. Without this a least-load strategy with no provider read a constant 0 for every
 * worker and degenerated into a round robin.
 */
final class NWorkBalancerLoads {
    private NWorkBalancerLoads() {
    }

    static double load(NWorkBalancerWorkerLoad load) {
        if (load == null) {
            return 0.0;
        }
        try {
            NWorkBalancerHostLoadMetrics m = load.hostLoadMetrics().get();
            if (m != null) {
                float hostLoad = m.hostLoadFactor();
                if (!Float.isNaN(hostLoad) && hostLoad > 0) {
                    return hostLoad;
                }
            }
        } catch (RuntimeException e) {
            // a failing metrics provider must not stop the balancer: fall back to the job count
        }
        return load.clusterActiveJobsCount();
    }
}
