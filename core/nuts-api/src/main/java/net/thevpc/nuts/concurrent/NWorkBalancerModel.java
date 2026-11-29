package net.thevpc.nuts.concurrent;

import net.thevpc.nuts.util.NGetter;

import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.*;

import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Model representation of a {@link NWorkBalancer}.
 * <p>
 * Holds the ID, strategy, worker configurations, options, and runtime context.
 * Primarily used as a basis for persistence, storing and restoring
 * {@link NWorkBalancer} configurations.
 * Can also be used to create or reconstruct {@link NWorkBalancer} instances.
 * </p>
 *
 * <p>
 * The {@link #copy()} and {@link #clone()} methods provide safe deep copies,
 * mainly useful for persistence or snapshotting purposes.
 * </p>
 *
 * @since 0.8.7
 */
public class NWorkBalancerModel implements Serializable, Cloneable, NCopiable {

    /**
     * Unique identifier of this work balancer.
     * Used for persistence and retrieval from a store.
     */
    private String id;

    /**
     * Optimistic-concurrency version maintained by the store (0 = never stored / legacy row).
     *
     * @since 1.2.0
     */
    private long version;

    /**
     * Arbitrary key/value options for this work balancer.
     * Can store any configuration needed for custom strategies or workers.
     */
    private Map<String, NElement> options = new HashMap<>();

    /**
     * Name of the strategy used by this work balancer.
     * Should correspond to a registered strategy name or a default strategy.
     */
    private String strategy;

    /**
     * List of worker configurations participating in this work balancer.
     * Each {@link NWorkBalancerWorkerModel} holds name, weight, options,
     * and host load metric provider.
     */
    private List<NWorkBalancerWorkerModel> workers;

    /**
     * Contextual metadata for this work balancer.
     * Stores runtime context, counters, or any additional state needed for persistence.
     */
    private NWorkBalancerModelContext context = new NWorkBalancerModelContext();

    /**
     * N work balancer model.
     *
     * @return n work balancer model result
     */
    /**
     * Load snapshots published by the nodes that balance over this model in cluster mode, one entry per
     * (node, worker) with a timestamp. Opaque encoded text so every store keeps it as is; null when
     * nobody publishes.
     *
     * @since 1.2.0
     */
    private String nodes;

    public NWorkBalancerModel() {
    }

    /**
     * Strategy.
     *
     * @return strategy result
     */
    @NGetter
    public String strategy() {
        return strategy;
    }

    /**
     * Strategy.
     *
     * @param strategy strategy
     * @return strategy result
     */
    public NWorkBalancerModel strategy(String strategy) {
        this.strategy = strategy;
        return this;
    }

    /**
     * Id.
     *
     * @return id result
     */
    @NGetter
    public String id() {
        return id;
    }

    /**
     * Id.
     *
     * @param id id
     * @return id result
     */
    @NGetter
    public NWorkBalancerModel id(String id) {
        this.id = id;
        return this;
    }

    /**
     * Options.
     *
     * @return options result
     */
    @NGetter
    public Map<String, NElement> options() {
        return options;
    }

    /**
     * Options.
     *
     * @param options options
     * @return options result
     */
    @NSetter
    public NWorkBalancerModel options(Map<String, NElement> options) {
        this.options = options;
        return this;
    }

    /**
     * Workers.
     *
     * @return workers result
     */
    @NGetter
    public List<NWorkBalancerWorkerModel> workers() {
        return workers;
    }

    /**
     * Workers.
     *
     * @param workers workers
     * @return workers result
     */
    @NSetter
    public NWorkBalancerModel workers(List<NWorkBalancerWorkerModel> workers) {
        this.workers = workers;
        return this;
    }

    /**
     * Context.
     *
     * @return context result
     */
    @NGetter
    public NWorkBalancerModelContext context() {
        return context;
    }

    /**
     * Context.
     *
     * @param context context
     * @return context result
     */
    @NSetter
    public NWorkBalancerModel context(NWorkBalancerModelContext context) {
        this.context = context;
        return this;
    }

    /**
     * @return opaque encoding of the per-node load snapshots (cluster mode), or null
     * @since 1.2.0
     */
    @NGetter
    public String nodes() {
        return nodes;
    }

    /**
     * @param nodes opaque encoding of the per-node load snapshots
     * @return this
     * @since 1.2.0
     */
    @NSetter
    public NWorkBalancerModel nodes(String nodes) {
        this.nodes = nodes;
        return this;
    }

    @Override
    public NWorkBalancerModel copy() {
        return clone();
    }

    @Override
    public NWorkBalancerModel clone() {
        NWorkBalancerModel copy = null;
        try {
            copy = (NWorkBalancerModel) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new NUnexpectedException(NMsg.ofC("clone unsupported for %s",getClass()),e);
        }
        copy.options = this.options == null ? null : new HashMap<>(this.options);
        copy.workers = this.workers == null ? null : workers.stream().map(x -> x.copy()).collect(Collectors.toList());
        copy.context = this.context == null ? null : this.context.clone();
        return copy;
    }


    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        NWorkBalancerModel that = (NWorkBalancerModel) o;
        return Objects.equals(id, that.id) && Objects.equals(options, that.options) && Objects.equals(strategy, that.strategy) && Objects.equals(workers, that.workers) && Objects.equals(context, that.context);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, options, strategy, workers, context);
    }

    @Override
    public String toString() {
        return NToStringBuilder.of(this).omitBlanks(true).omitProcessingSuppliers(true)
                .add("id", id)
                .add("context", context)
                .add("strategy", strategy)
                .add("options", options)
                .add("workers", workers)
                .build();
    }

    /**
     * @param version optimistic-concurrency version (set by the store on load)
     * @return this
     * @since 1.2.0
     */
    public NWorkBalancerModel version(long version) {
        this.version = version;
        return this;
    }

    /**
     * @return optimistic-concurrency version (0 = never stored / legacy row)
     * @since 1.2.0
     */
    @NGetter
    public long version() {
        return version;
    }
}
