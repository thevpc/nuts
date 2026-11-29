package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.*;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.concurrent.NCallable;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.time.NDuration;

import java.util.Arrays;
import java.util.Objects;

class NRateLimitValueImpl implements NRateLimitValue {
    private NRateLimitValueFactoryImpl factory;
    private NRateLimitValueStore store;
    private String id;

    public NRateLimitValueImpl(NRateLimitValueModel data, NRateLimitValueFactoryImpl factory) {
        this.id = data.id();
        this.factory = factory;
        this.store = factory.store();
    }

    public NRateLimitValueModel model() {
        return store.load(id);
    }

    public NRateLimitValueResult take() {
        return take(1);
    }

    @Override
    public NRateLimitValueResult take(int count) {
        return consume(count).toResult(id, -1);
    }

    /**
     * Outcome of one consume attempt (after the CAS loop).
     */
    private static final class Consumed {
        final boolean success;
        /**
         * rule that rejected the attempt, null on success or contention
         */
        final String faultyRule;
        /**
         * max wait among rejecting rules, -1 when unknown
         */
        final long waitMs;
        final boolean contention;
        final boolean missing;

        Consumed(boolean success, String faultyRule, long waitMs, boolean contention, boolean missing) {
            this.success = success;
            this.faultyRule = faultyRule;
            this.waitMs = waitMs;
            this.contention = contention;
            this.missing = missing;
        }

        NRateLimitValueResult toResult(String id, long waitedMs) {
            if (success) {
                return new NRateLimitValueResultImpl(true, null, null);
            }
            NDuration retryAfter = waitMs >= 0 ? NDuration.ofMillis(waitMs) : null;
            NMsg msg;
            if (missing) {
                msg = NMsg.ofC("rate limit %s not found in store (closed or deleted)", id);
            } else if (contention) {
                msg = NMsg.ofC("rate limit %s: could not commit to the store after %s attempts (concurrent updates); failing closed", id, NConcurrentCas.DEFAULT_ATTEMPTS);
            } else if (waitedMs >= 0) {
                msg = NMsg.ofC("rate limit exceeded (%s) for %s after %s ms", faultyRule, id, waitedMs);
            } else {
                msg = NMsg.ofC("rate limit exceeded (%s) for %s", faultyRule, id);
            }
            return new NRateLimitValueResultImpl(false, null, msg, retryAfter);
        }
    }

    /**
     * The one consume path shared by take and claim:
     * {@code load -> tryConsume on every rule -> compareAndSave(next, loadedVersion)}, retried
     * on version conflicts (bounded), then fail closed. A rejected attempt writes nothing,
     * so tokens consumed on the rules that accepted it are not lost.
     * The per-id local lock is only a node-local fast path that keeps this JVM's threads from
     * conflicting with each other (and does not serialise other ids); cross-node correctness
     * comes from the CAS.
     */
    private Consumed consume(int count) {
        for (int attempt = 0; attempt < NConcurrentCas.DEFAULT_ATTEMPTS; attempt++) {
            synchronized (NConcurrentCas.localLock(store, id)) {
                NRateLimitValueModel model = model();
                if (model == null) {
                    return new Consumed(false, null, -1, false, true);
                }
                NRateLimitRuleModel[] ruleModels = model.rules() == null ? new NRateLimitRuleModel[0] : model.rules();
                NRateLimitRule[] rules = new NRateLimitRule[ruleModels.length];
                String faulty = null;
                long waitMs = 0;
                boolean unknownWait = false;
                for (int i = 0; i < ruleModels.length; i++) {
                    NRateLimitRule rule = factory.createRule(ruleModels[i]);
                    rules[i] = rule;
                    if (!rule.tryConsume(count)) {
                        if (faulty == null) {
                            faulty = ruleModels[i].id();
                        }
                        long w = rule.nextAvailableMillis(count);
                        if (w < 0) {
                            unknownWait = true; // a rule that cannot say when: do not promise a retry time
                        } else {
                            waitMs = Math.max(waitMs, w);
                        }
                    }
                }
                if (faulty != null) {
                    return new Consumed(false, faulty, unknownWait ? -1 : waitMs, false, false);
                }
                NRateLimitValueModel next = new NRateLimitValueModel(
                        id, System.currentTimeMillis(),
                        Arrays.stream(rules).map(NRateLimitRule::toModel).toArray(NRateLimitRuleModel[]::new)
                );
                if (store.compareAndSave(next, model.version())) {
                    return new Consumed(true, null, 0, false, false);
                }
            }
            if (!NConcurrentCas.backoff(attempt)) {
                break;
            }
        }
        return new Consumed(false, null, -1, true, false);
    }

    @Override
    public NRateLimitValueResult takeAndRun(Runnable runnable) {
        return takeAndRun(1, runnable);
    }

    @Override
    public NRateLimitValueResult takeAndRun(int count, Runnable runnable) {
        return take(count).onSuccess(runnable);
    }

    @Override
    public <T> NRateLimitValueResult takeAndCall(int count, NCallable<T> callable) {
        return take(count).onSuccessCall(callable);
    }

    @Override
    public <T> NRateLimitValueResult takeAndCall(NCallable<T> callable) {
        return take().onSuccessCall(callable);
    }

    @Override
    public NRateLimitValueResult claim(int count) {
        return claim(count, (NDuration) null);
    }

    @Override
    public NRateLimitValueResult claim(int count, NDuration timeout) {
        long start = System.currentTimeMillis();
        long maxWaitTimeMillis = (timeout != null) ? timeout.toMillis() : -1;
        long deadline = (timeout != null) ? start + timeout.toMillis() : Long.MAX_VALUE;
        while (true) {
            Consumed c = consume(count);
            if (c.success || c.missing) {
                return c.toResult(id, -1);
            }
            long shouldWaitForMs = c.waitMs;
            if (shouldWaitForMs <= 0) {
                shouldWaitForMs = 10;
            }
            if (maxWaitTimeMillis > 0) {
                long now = System.currentTimeMillis();
                if (now >= deadline) {
                    return c.toResult(id, maxWaitTimeMillis);
                }
                shouldWaitForMs = Math.min(shouldWaitForMs, Math.max(1, deadline - now));
            }
            try {
                Thread.sleep(shouldWaitForMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return c.toResult(id, maxWaitTimeMillis);
            }
        }
    }

    @Override
    public NRateLimitValueResult claimAndRun(Runnable runnable) {
        return claim(1).onSuccess(runnable);
    }

    @Override
    public <T> NRateLimitValueResult claimAndCall(int count, NCallable<T> callable) {
        return claim(count).onSuccessCall(callable);
    }

    @Override
    public <T> NRateLimitValueResult claimAndCall(NDuration timeout, NCallable<T> callable) {
        return claim(1, timeout).onSuccessCall(callable);
    }

    @Override
    public <T> NRateLimitValueResult claimAndCall(int count, NDuration timeout, NCallable<T> callable) {
        return claim(count, timeout).onSuccessCall(callable);
    }

    @Override
    public NRateLimitValueResult claimAndRun(int count, Runnable runnable) {
        return claim(count).onSuccess(runnable);
    }

    @Override
    public NRateLimitValueResult claimAndRun(NDuration timeout, Runnable runnable) {
        return claim(1, timeout).onSuccess(runnable);
    }

    @Override
    public NRateLimitValueResult claimAndRun(int count, NDuration timeout, Runnable runnable) {
        return claim(count, timeout).onSuccess(runnable);
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        NRateLimitValueImpl that = (NRateLimitValueImpl) o;
        return Objects.equals(factory, that.factory) && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(factory, id);
    }

    @Override
    public NElement describe() {
        return model().describe();
    }

    /**
     * Deletes the stored state (kept for compatibility: note that for a store shared by
     * several nodes this resets the limiter for all of them).
     */
    @Override
    public void close() {
        synchronized (NConcurrentCas.localLock(store, id)) {
            store.delete(id);
        }
    }
}
