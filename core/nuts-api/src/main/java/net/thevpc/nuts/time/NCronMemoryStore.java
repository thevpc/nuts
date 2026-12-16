package net.thevpc.nuts.time;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * In-memory {@link NCronStore}, sufficient for a single JVM and useful as a
 * reference implementation of the claim protocol.
 *
 * @author thevpc
 * @since 1.2.0
 */
public class NCronMemoryStore implements NCronStore {

    private final Map<String, NCronSchedule> schedules = new LinkedHashMap<>();

    @Override
    public synchronized NCronSchedule load(String id) {
        NCronSchedule schedule = id == null ? null : schedules.get(id);
        return schedule == null ? null : schedule.copy();
    }

    @Override
    public synchronized void save(NCronSchedule schedule) {
        if (schedule == null || schedule.id() == null || schedule.id().isEmpty()) {
            throw new IllegalArgumentException("cron schedule id is required");
        }
        schedules.put(schedule.id(), schedule.copy());
    }

    @Override
    public synchronized boolean delete(String id) {
        return id != null && schedules.remove(id) != null;
    }

    @Override
    public synchronized List<NCronSchedule> list() {
        List<NCronSchedule> ret = new ArrayList<>();
        for (NCronSchedule schedule : schedules.values()) {
            ret.add(schedule.copy());
        }
        return ret;
    }

    @Override
    public synchronized List<NCronSchedule> claimDue(Instant now, int limit, String owner,
                                                     Instant leaseUntil) {
        List<NCronSchedule> due = new ArrayList<>();
        for (NCronSchedule schedule : schedules.values()) {
            if (!schedule.enabled()) {
                continue;
            }
            Instant next = schedule.nextRunAt();
            if (next == null || next.isAfter(now)) {
                continue;
            }
            Instant lease = schedule.leaseUntil();
            if (lease != null && lease.isAfter(now)) {
                continue;
            }
            schedule.owner(owner).leaseUntil(leaseUntil).version(schedule.version() + 1);
            due.add(schedule.copy());
        }
        due.sort(Comparator.comparing(NCronSchedule::nextRunAt,
                Comparator.nullsLast(Comparator.naturalOrder())));
        if (due.size() > limit) {
            due = new ArrayList<>(due.subList(0, limit));
        }
        return due;
    }

    @Override
    public synchronized boolean finish(String id, String owner, Instant lastRunAt,
                                       Instant nextRunAt, String result) {
        NCronSchedule schedule = id == null ? null : schedules.get(id);
        if (schedule == null) {
            return false;
        }
        if (schedule.owner() == null || owner == null || !schedule.owner().equals(owner)) {
            return false;
        }
        schedule.lastRunAt(lastRunAt)
                .nextRunAt(nextRunAt)
                .lastResult(result)
                .owner(null)
                .leaseUntil(null)
                .version(schedule.version() + 1);
        return true;
    }
}
