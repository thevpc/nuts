package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NRateLimitRuleModel;
import net.thevpc.nuts.concurrent.NRateLimitDefaultStrategy;
import net.thevpc.nuts.concurrent.NRateLimitRule;

import java.time.Duration;
import java.time.Instant;

public class NRateLimitBucketRule implements NRateLimitRule {
    private String id;
    private int capacity;
    private Duration duration;
    private int available;
    private Instant lastRefill;

    public NRateLimitBucketRule(NRateLimitRuleModel model) {
        this.id = model.id();
        this.capacity = model.capacity();
        this.available = (int)model.available();

        this.duration = model.duration() == 0 ? null : Duration.ofMillis(model.duration());
        this.lastRefill = model.lastRefill() == 0 ? null : Instant.ofEpochMilli(model.lastRefill());
    }

    @Override
    public synchronized boolean tryConsume(int count) {
        refill();
        if (available >= count) {
            available -= count;
            return true;
        }
        return false;
    }

    @Override
    public synchronized long nextAvailableMillis(int count) {
        refill();
        if (available >= count) return 0;
        if (duration == null || lastRefill == null || count > capacity) {
            return -1; // never available (or unknown): the caller must not promise a retry time
        }
        // tokens come back in whole periods (see refill), so the earliest moment where the bucket
        // can hold the requested count again is the end of the current period, not "a fraction of
        // a period per missing token": telling a client to retry earlier would only get it rejected again
        long elapsed = Math.max(0, Duration.between(lastRefill, Instant.now()).toMillis());
        return Math.max(duration.toMillis() - elapsed, 0);
    }

    public synchronized void refill() {
        if (duration == null) {
            if (lastRefill == null) {
                lastRefill = Instant.now();
                available = capacity;
            }
            return;
        }
        if (lastRefill == null) {
            // First time refill, assume bucket fully available
            lastRefill = Instant.now();
            available = capacity;
            return;
        }
        long periodMs = duration.toMillis();
        long elapsed = Duration.between(lastRefill, Instant.now()).toMillis();
        if (elapsed >= periodMs) {
            long cycles = elapsed / periodMs;
            available = Math.min(capacity, available + (int)(cycles * capacity));
            lastRefill = lastRefill.plusMillis(cycles * periodMs);
        }
    }

    @Override
    public synchronized NRateLimitRuleModel toModel() {
        return new NRateLimitRuleModel(id,
                NRateLimitDefaultStrategy.BUCKET.id(),
                capacity, duration==null?0:duration.toMillis(), available, lastRefill == null ? 0 : lastRefill.toEpochMilli(),new byte[0]);
    }

    @Override
    public String toString() {
        return "Bucket{" +
                "id='" + id + '\'' +
                ", capacity=" + capacity +
                ", duration=" + duration +
                '}';
    }
}
