package net.thevpc.nuts.concurrent;

import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.util.NSetter;

/**
 * Builder for creating a {@link NWorkBalancer}.
 * Allows adding workers, setting options, and selecting a balancing strategy.
 *
 * @param <T> the type returned by the call
 * @since 0.8.7
 */
public interface NWorkBalancerBuilder<T> {
    /**
     * Adds a worker to this call.
     *
     * @param workerName unique name of the worker
     * @return a WorkerBuilder to configure worker-specific options
     */
    WorkerBuilder<T> addWorker(String workerName);

    /**
     * Removes a worker from this call.
     *
     * @param workerName name of the worker to remove
     * @return this builder
     */
    NWorkBalancerBuilder<T> remove(String workerName);

    /**
     * Sets the strategy to use by name.
     *
     * @param strategy strategy name (must be registered in the factory)
     * @return this builder
     */
    NWorkBalancerBuilder<T> strategy(String strategy);

    /**
     * Sets a default strategy implementation.
     *
     * @param strategy default strategy object
     * @return this builder
     */
    @NSetter
    NWorkBalancerBuilder<T> strategy(NWorkBalancerDefaultStrategy strategy);


    /**
     * Sets a global option for this call.
     *
     * @param optionName  option key
     * @param optionValue option value
     * @return this builder
     */
    NWorkBalancerBuilder<T> setOption(String optionName, NElement optionValue);

    /**
     * Shares the load of this balancer with the other nodes that use the same id and store: every
     * heartbeat period (default 2 s, option {@code cluster.heartbeat-ms}) the node publishes how many jobs
     * it runs on each worker and reads the other nodes' numbers, so least-load strategies see the whole
     * fleet. Costs one read and one conditional write of the balancer row per node per period, nothing per
     * job. The balancer must be {@code close()}d to stop publishing.
     *
     * @param enabled true to share the load
     * @return this
     * @since 1.2.0
     */
    default NWorkBalancerBuilder<T> cluster(boolean enabled) {
        return setOption("cluster", NElement.ofBoolean(enabled));
    }

    /**
     * Worker-specific configuration builder.
     */
    interface WorkerBuilder<T> {
        /**
         * With option.
         *
         * @param optionName option name
         * @param optionValue option value
         * @return with option result
         */
        WorkerBuilder<T> withOption(String optionName, NElement optionValue);

        /**
         * With weight.
         *
         * @param weight weight
         * @return with weight result
         */
        WorkerBuilder<T> withWeight(float weight);

        /**
         * Sets the host load provider for this worker.
         * This provider will be used by strategies to calculate worker load.
         *
         * @param hostLoadMetricsProvider provider for metrics and host load
         * @return this builder
         */
        WorkerBuilder<T> withHostLoadMetricsProvider(NWorkBalancerHostLoadMetricProvider hostLoadMetricsProvider);

        /**
         * Returns to the main call builder for further configuration.
         *
         * @return main call builder
         */
        NWorkBalancerBuilder<T> then();
        /**
         * Adds the specified worker.
         *
         * @param workerName worker name
         * @return add worker result
         */
        WorkerBuilder<T> addWorker(String workerName);

        /**
         * Build.
         *
         * @return build result
         */
        NWorkBalancer<T> build();
    }

    /**
     * Builds the configured {@link NWorkBalancer}.
     *
     * @return a new call
     */
    NWorkBalancer<T> build();
}
