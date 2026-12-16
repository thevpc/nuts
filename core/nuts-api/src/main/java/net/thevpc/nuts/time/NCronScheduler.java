package net.thevpc.nuts.time;

import net.thevpc.nuts.io.NErr;
import net.thevpc.nuts.text.NMsg;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Executes cron schedules with a pluggable {@link NCronStore}.
 * <p>
 * The scheduler is deliberately thin: every occurrence is computed from
 * {@link NCron#nextAfter(Instant, ZoneId)}, and all state lives in the store.
 * The default store is in-memory ({@link NCronMemoryStore}); passing a JDBC
 * backed {@link NCronStore} makes schedules persistent and shareable between
 * processes, with the claim protocol documented on {@link NCronStore}.
 * <p>
 * Execution model:
 * <ul>
 *     <li>one poller thread claims due schedules and hands them to a small
 *     worker pool, so a slow task does not block other schedules;</li>
 *     <li>a schedule is not claimed again while its lease is active, and its
 *     next occurrence is computed from the moment the task finishes, so runs
 *     never overlap (a run longer than the interval simply skips the missed
 *     occurrences);</li>
 *     <li>handler failures are reported through the error handler and do not
 *     stop the scheduler; the failure is recorded in
 *     {@link NCronSchedule#lastResult()}.</li>
 * </ul>
 * <p>
 * Threads are non daemon by default so that a command line application that
 * starts a scheduler stays alive; call {@link #stop()} or use
 * {@code daemon(true)} to change that.
 *
 * @author thevpc
 * @since 1.2.0
 */
public final class NCronScheduler implements AutoCloseable {

    private static final String THREAD_PREFIX = "nuts-cron-";
    private static final AtomicInteger THREAD_SEQUENCE = new AtomicInteger();

    private final NCronStore store;
    private final ZoneId zone;
    private final Clock clock;
    private final String owner;
    private final Duration pollInterval;
    private final Duration lease;
    private final Duration stopTimeout;
    private final int workers;
    private final int maxClaim;
    private final boolean daemon;
    private final BiConsumer<NCronSchedule, Throwable> errorHandler;

    private final Map<String, Consumer<NCronSchedule>> handlers = new ConcurrentHashMap<>();
    private final Map<String, NCron> parsed = new ConcurrentHashMap<>();
    private final Object lifecycle = new Object();

    private ScheduledExecutorService poller;
    private ExecutorService workerPool;
    private volatile boolean started;

    private NCronScheduler(Builder builder) {
        this.store = builder.store == null ? new NCronMemoryStore() : builder.store;
        this.zone = builder.zone == null ? ZoneId.systemDefault() : builder.zone;
        this.clock = builder.clock == null ? Clock.system(zone) : builder.clock;
        this.owner = builder.owner == null ? defaultOwner() : builder.owner;
        this.pollInterval = builder.pollInterval;
        this.lease = builder.lease;
        this.stopTimeout = builder.stopTimeout;
        this.workers = builder.workers;
        this.maxClaim = builder.maxClaim;
        this.daemon = builder.daemon;
        this.errorHandler = builder.errorHandler == null
                ? NCronScheduler::defaultErrorHandler : builder.errorHandler;
        this.handlers.putAll(builder.handlers);
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates a scheduler with the default settings (in-memory store, not
     * started yet).
     *
     * @return scheduler
     */
    public static NCronScheduler of() {
        return builder().build();
    }

    public NCronStore store() {
        return store;
    }

    public String owner() {
        return owner;
    }

    public boolean isStarted() {
        return started;
    }

    /**
     * Registers (or replaces) the handler bound to a schedule name.
     * <p>
     * Handlers can be registered before or after schedules are loaded from the
     * store, which is what makes a pre-populated JDBC store usable.
     *
     * @param name    handler name
     * @param handler handler
     * @return this
     */
    public NCronScheduler handler(String name, Consumer<NCronSchedule> handler) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("cron handler name is required");
        }
        if (handler == null) {
            throw new IllegalArgumentException("cron handler is required");
        }
        handlers.put(name, handler);
        return this;
    }

    /**
     * Schedules a task under its name (the name doubles as the schedule id).
     *
     * @param name       unique schedule/handler name
     * @param expression cron expression
     * @param task       task to run
     * @return this
     */
    public NCronScheduler schedule(String name, String expression, Runnable task) {
        if (task == null) {
            throw new IllegalArgumentException("cron task is required");
        }
        return schedule(new NCronSchedule().id(name).name(name).expression(expression),
                schedule -> task.run());
    }

    /**
     * Schedules a task with an explicit schedule record.
     *
     * @param schedule schedule to store (id and expression are required)
     * @param handler  handler to run
     * @return this
     */
    public NCronScheduler schedule(NCronSchedule schedule, Consumer<NCronSchedule> handler) {
        if (schedule == null) {
            throw new IllegalArgumentException("cron schedule is required");
        }
        if (schedule.id() == null || schedule.id().isEmpty()) {
            throw new IllegalArgumentException("cron schedule id is required");
        }
        if (schedule.expression() == null || schedule.expression().trim().isEmpty()) {
            throw new IllegalArgumentException("cron schedule expression is required");
        }
        NCron cron = NCron.of(schedule.expression());
        parsed.put(schedule.expression(), cron);
        if (schedule.name() == null || schedule.name().isEmpty()) {
            schedule.name(schedule.id());
        }
        if (schedule.nextRunAt() == null) {
            schedule.nextRunAt(cron.nextAfter(clock.instant(), zone));
        }
        if (handler != null) {
            handlers.put(schedule.name(), handler);
        }
        store.save(schedule);
        return this;
    }

    /**
     * Removes a schedule. A run already in progress is not interrupted.
     *
     * @param id schedule id
     * @return true when removed
     */
    public boolean cancel(String id) {
        return store.delete(id);
    }

    /**
     * Starts polling. Idempotent.
     *
     * @return this
     */
    public NCronScheduler start() {
        synchronized (lifecycle) {
            if (started) {
                return this;
            }
            started = true;
            workerPool = Executors.newFixedThreadPool(workers, threadFactory("worker"));
            poller = Executors.newSingleThreadScheduledExecutor(threadFactory("poller"));
            poller.scheduleWithFixedDelay(this::tickQuietly, 0,
                    Math.max(1, pollInterval.toMillis()), TimeUnit.MILLISECONDS);
        }
        return this;
    }

    /**
     * Stops polling and waits briefly for running tasks.
     *
     * @return this
     */
    public NCronScheduler stop() {
        ScheduledExecutorService currentPoller;
        ExecutorService currentWorkers;
        synchronized (lifecycle) {
            if (!started) {
                return this;
            }
            started = false;
            currentPoller = poller;
            currentWorkers = workerPool;
            poller = null;
            workerPool = null;
        }
        if (currentPoller != null) {
            currentPoller.shutdownNow();
        }
        if (currentWorkers != null) {
            if (Thread.currentThread().getName().startsWith(THREAD_PREFIX)) {
                currentWorkers.shutdownNow();
            } else {
                currentWorkers.shutdown();
                try {
                    if (!currentWorkers.awaitTermination(stopTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                        currentWorkers.shutdownNow();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    currentWorkers.shutdownNow();
                }
            }
        }
        return this;
    }

    @Override
    public void close() {
        stop();
    }

    public ZoneId zone() {
        return zone;
    }

    // --------------------------------------------------------------- internals

    private ThreadFactory threadFactory(String role) {
        return runnable -> {
            Thread thread = new Thread(runnable,
                    THREAD_PREFIX + role + "-" + THREAD_SEQUENCE.incrementAndGet());
            thread.setDaemon(daemon);
            return thread;
        };
    }

    private void tickQuietly() {
        try {
            tick();
        } catch (Throwable ex) {
            notifyError(null, ex);
        }
    }

    private void tick() {
        Instant now = clock.instant();
        List<NCronSchedule> due = store.claimDue(now, maxClaim, owner, now.plus(lease));
        for (NCronSchedule schedule : due) {
            ExecutorService pool = workerPool;
            if (pool == null) {
                return;
            }
            try {
                pool.execute(() -> execute(schedule));
            } catch (RejectedExecutionException ex) {
                // the lease will expire and the schedule will be claimed again
                notifyError(schedule, ex);
            }
        }
    }

    private void execute(NCronSchedule schedule) {
        Instant startedAt = clock.instant();
        Throwable failure = null;
        String result;
        try {
            Consumer<NCronSchedule> handler = handlers.get(schedule.name());
            if (handler == null) {
                throw new IllegalStateException("no handler registered for '" + schedule.name() + "'");
            }
            handler.accept(schedule);
            result = "OK";
        } catch (Throwable ex) {
            failure = ex;
            result = "ERROR: " + describe(ex);
        }
        Instant next;
        try {
            next = cron(schedule.expression()).nextAfter(clock.instant(), zone);
        } catch (RuntimeException ex) {
            next = null;
            result = "ERROR: invalid expression: " + describe(ex);
        }
        try {
            store.finish(schedule.id(), owner, startedAt, next, result);
        } catch (RuntimeException ex) {
            notifyError(schedule, ex);
        }
        if (failure != null) {
            notifyError(schedule, failure);
        }
    }

    private NCron cron(String expression) {
        NCron cron = parsed.get(expression);
        if (cron == null) {
            cron = NCron.of(expression);
            parsed.put(expression, cron);
        }
        return cron;
    }

    private void notifyError(NCronSchedule schedule, Throwable error) {
        try {
            errorHandler.accept(schedule, error);
        } catch (RuntimeException ignore) {
            // never let error reporting break the scheduler
        }
    }

    private static String defaultOwner() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception ex) {
            host = "localhost";
        }
        return host + "-" + UUID.randomUUID();
    }

    private static void defaultErrorHandler(NCronSchedule schedule, Throwable error) {
        NErr.println(NMsg.ofC("[nuts-cron] %s failed: %s",
                schedule == null ? "scheduler" : schedule.id(), describe(error)));
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        String text = message == null ? error.getClass().getSimpleName() : message;
        return text.length() <= 300 ? text : text.substring(0, 300) + "...";
    }

    /**
     * Builder for {@link NCronScheduler}.
     */
    public static final class Builder {

        private NCronStore store;
        private ZoneId zone;
        private Clock clock;
        private String owner;
        private Duration pollInterval = Duration.ofSeconds(1);
        private Duration lease = Duration.ofMinutes(5);
        private Duration stopTimeout = Duration.ofSeconds(2);
        private int workers = 4;
        private int maxClaim = 16;
        private boolean daemon;
        private BiConsumer<NCronSchedule, Throwable> errorHandler;
        private final Map<String, Consumer<NCronSchedule>> handlers = new LinkedHashMap<>();

        private Builder() {
        }

        public Builder store(NCronStore store) {
            this.store = store;
            return this;
        }

        public Builder zone(ZoneId zone) {
            this.zone = zone;
            return this;
        }

        public Builder clock(Clock clock) {
            this.clock = clock;
            return this;
        }

        public Builder owner(String owner) {
            this.owner = owner;
            return this;
        }

        public Builder pollInterval(Duration pollInterval) {
            if (pollInterval == null || pollInterval.isNegative() || pollInterval.isZero()) {
                throw new IllegalArgumentException("cron poll interval must be positive");
            }
            this.pollInterval = pollInterval;
            return this;
        }

        public Builder lease(Duration lease) {
            if (lease == null || lease.isNegative() || lease.isZero()) {
                throw new IllegalArgumentException("cron lease must be positive");
            }
            this.lease = lease;
            return this;
        }

        public Builder stopTimeout(Duration stopTimeout) {
            if (stopTimeout == null || stopTimeout.isNegative() || stopTimeout.isZero()) {
                throw new IllegalArgumentException("cron stop timeout must be positive");
            }
            this.stopTimeout = stopTimeout;
            return this;
        }

        public Builder workers(int workers) {
            if (workers < 1) {
                throw new IllegalArgumentException("cron workers must be at least 1");
            }
            this.workers = workers;
            return this;
        }

        public Builder maxClaim(int maxClaim) {
            if (maxClaim < 1) {
                throw new IllegalArgumentException("cron maxClaim must be at least 1");
            }
            this.maxClaim = maxClaim;
            return this;
        }

        /**
         * Daemon threads let the JVM exit without stopping the scheduler.
         * Default false so command line users keep their process alive.
         *
         * @param daemon daemon flag
         * @return this
         */
        public Builder daemon(boolean daemon) {
            this.daemon = daemon;
            return this;
        }

        public Builder handler(String name, Consumer<NCronSchedule> handler) {
            this.handlers.put(name, handler);
            return this;
        }

        public Builder errorHandler(BiConsumer<NCronSchedule, Throwable> errorHandler) {
            this.errorHandler = errorHandler;
            return this;
        }

        public NCronScheduler build() {
            return new NCronScheduler(this);
        }
    }
}
