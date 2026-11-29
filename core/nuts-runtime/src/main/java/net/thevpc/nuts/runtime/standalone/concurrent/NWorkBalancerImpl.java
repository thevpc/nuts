package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.concurrent.NCallable;
import net.thevpc.nuts.util.NOptional;

import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public class NWorkBalancerImpl<T> implements NWorkBalancer<T> {

    final NWorkBalancerStrategy strategy;

    final List<NWorkBalancerRunningJob> runningJobs = Collections.synchronizedList(new ArrayList<>());
    private final NWorkBalancerFactoryImpl factory;
    private final NWorkBalancerStore store;
    final NWorkBalancerModel model;
    private final Map<String, NWorkBalancerWorkerLoadImpl> workBalancerWorkerLoadMap = new HashMap<>();
    private final Map<String, NWorkBalancerWorkerModel> workBalancerWorkerModelMap = new HashMap<>();
    /**
     * non null in cluster mode ({@code NWorkBalancerBuilder.cluster(true)}): the load is shared through the store
     */
    private final NWorkBalancerCluster cluster;

    public NWorkBalancerImpl(NWorkBalancerModel model, NWorkBalancerFactoryImpl factory) {
        this.model = model;
        this.strategy = factory.createStrategy(model.strategy());
        this.factory = factory;
        this.store = factory.store();
        _updateModel();
        if (isClusterEnabled(model)) {
            long interval = NWorkBalancerCluster.DEFAULT_INTERVAL_MS;
            NElement o = model.options() == null ? null : model.options().get("cluster.heartbeat-ms");
            if (o != null) {
                interval = o.asLongValue().orElse(interval);
            }
            this.cluster = new NWorkBalancerCluster(store, model.id(), interval, this::localSnapshot, this::seed);
            for (NWorkBalancerWorkerLoadImpl l : workBalancerWorkerLoadMap.values()) {
                final String worker = l.worker.name();
                l.othersActive = () -> cluster.othersActive(worker);
            }
            this.cluster.start();
        } else {
            this.cluster = null;
        }
    }

    private static boolean isClusterEnabled(NWorkBalancerModel model) {
        NElement o = model.options() == null ? null : model.options().get("cluster");
        return o != null && o.asBooleanValue().orElse(false);
    }

    /**
     * what a node writes when it creates the row: the identity of the balancer and its workers by name and
     * weight. Options and metric providers stay local (they are code, and the strategy and workers of the
     * running instance always win over what is stored).
     */
    private NWorkBalancerModel seed() {
        NWorkBalancerModel s = new NWorkBalancerModel().id(model.id()).strategy(model.strategy());
        List<NWorkBalancerWorkerModel> ws = new ArrayList<>();
        if (model.workers() != null) {
            for (NWorkBalancerWorkerModel w : model.workers()) {
                ws.add(new NWorkBalancerWorkerModel().name(w.name()).weight(w.weight()));
            }
        }
        s.workers(ws);
        s.options(new HashMap<>());
        return s;
    }

    private List<NWorkBalancerCluster.Entry> localSnapshot() {
        List<NWorkBalancerCluster.Entry> all = new ArrayList<>();
        for (NWorkBalancerWorkerLoadImpl l : workBalancerWorkerLoadMap.values()) {
            all.add(new NWorkBalancerCluster.Entry(null, l.worker.name(), l.activeJobsCount.get(), l.totalJobsCount.get(),
                    l.succeededJobCount.get(), l.failedJobsCount.get(), l.completedJobsTotalDurationNano.get(), 0));
        }
        return all;
    }

    /**
     * the strategy variables: shared through the store in cluster mode, local otherwise
     */
    NWorkBalancerModelContext context() {
        if (cluster != null) {
            NWorkBalancerModelContext c = cluster.sharedContext();
            if (c != null) {
                return c;
            }
        }
        return model.context();
    }

    void updateContext(Consumer<NWorkBalancerModelContext> change) {
        if (cluster != null) {
            cluster.updateContext(change);
            return;
        }
        synchronized (model) {
            if (model.context() == null) {
                model.context(new NWorkBalancerModelContext());
            }
            if (model.context().variables() == null) {
                model.context().variables(new HashMap<>());
            }
            change.accept(model.context());
        }
    }

    private void _updateModel() {
        workBalancerWorkerLoadMap.clear();
        workBalancerWorkerModelMap.clear();
        if (model.workers() != null) {
            int workerIndex = 0;
            for (NWorkBalancerWorkerModel w : model.workers()) {
                workBalancerWorkerModelMap.put(w.name(), w);
                workBalancerWorkerLoadMap.put(w.name(), new NWorkBalancerWorkerLoadImpl(w, workerIndex));
                workerIndex++;
            }
        }
    }

    @Override
    public NCallable<T> of(String name, NWorkBalancerJob<T> job) {
        return new NCallableFromJob(this, name, job);
    }

    NWorkBalancerWorkerLoadImpl selectWorker() {
        WorkBalancerStrategyContextImpl w = new WorkBalancerStrategyContextImpl(model, this);
        String s = strategy.selectWorker(w);
        return NOptional.ofNamed(workBalancerWorkerLoadMap.get(s), s).get();
    }

    @Override
    public List<NWorkBalancerRunningJob> runningJobs() {
        return Collections.unmodifiableList(new ArrayList<>(runningJobs));
    }

    @Override
    public boolean isRunning() {
        return !runningJobs.isEmpty();
    }

    @Override
    public int runningJobsCount() {
        return runningJobs.size();
    }

    @Override
    public List<NWorkBalancerWorker> workers() {
        if (model.workers() == null) return Collections.emptyList();
        return model.workers().stream().map(NWorkBalancerWorkerImpl::new).collect(Collectors.toList());
    }

    @Override
    public NOptional<NWorkBalancerWorkerLoad> getWorkerLoad(String workerName) {
        NWorkBalancerWorkerLoadImpl worker = workBalancerWorkerLoadMap.get(workerName);
        return NOptional.ofNamed(worker, workerName);
    }

    @Override
    public Map<String, NWorkBalancerWorkerLoad> workerLoads() {
        if (model.workers() == null) return Collections.emptyMap();
        Map<String, NWorkBalancerWorkerLoad> map = new HashMap<>();
        for (NWorkBalancerWorkerModel w : model.workers()) {
            getWorkerLoad(w.name()).ifPresent(l -> map.put(w.name(), l));
        }
        return map;
    }

    @Override
    public NOptional<NElement> getOption(String name) {
        if (model.options() != null && model.options().containsKey(name)) {
            return NOptional.of(model.options().get(name));
        }
        return NOptional.ofEmpty();
    }

    @Override
    public Map<String, NElement> options() {
        return model.options() != null ? Collections.unmodifiableMap(model.options()) : Collections.emptyMap();
    }

    /**
     * Cluster mode: stops publishing and removes this node's entries; the row, shared by the other nodes,
     * is left alone. Without cluster mode the stored state is deleted, as before.
     */
    @Override
    public void close() {
        if (cluster != null) {
            cluster.stop();
            return;
        }
        synchronized (store) {
            store.delete(model.id());
        }
    }
}
