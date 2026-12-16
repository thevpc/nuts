package net.thevpc.nuts.time;

import java.time.Instant;
import java.util.List;

/**
 * Persistence seam of the cron subsystem.
 * <p>
 * The default implementation is {@link NCronMemoryStore} (single JVM). A JDBC,
 * file or clustered implementation can be supplied to
 * {@link NCronScheduler.Builder#store(NCronStore)} without changing the
 * scheduler.
 * <p>
 * Implementations shared between processes must honour the claim protocol:
 * <ul>
 *     <li>{@link #claimDue} atomically selects enabled schedules whose
 *     {@code nextRunAt} is due and whose lease has expired, marks them as owned
 *     by the caller until {@code leaseUntil}, and returns copies. Two concurrent
 *     callers must never receive the same schedule.</li>
 *     <li>{@link #finish} updates the schedule only when the caller still owns
 *     the claim, and returns false otherwise. It stores the last run, the next
 *     occurrence and a short result string, and clears the lease.</li>
 *     <li>{@link #save} is idempotent by {@code id} and must not erase the
 *     claim fields of a schedule that another worker currently owns (or must
 *     at least not make it claimable before its lease expires).</li>
 * </ul>
 * A typical JDBC schema is:
 * <pre>
 * create table nuts_cron_schedule (
 *   id varchar(128) primary key,
 *   name varchar(128) not null,
 *   expression varchar(128) not null,
 *   enabled boolean not null,
 *   payload varchar(4000),
 *   next_run_at timestamp null,
 *   last_run_at timestamp null,
 *   last_result varchar(1000),
 *   owner varchar(128),
 *   lease_until timestamp null,
 *   version bigint not null
 * );
 * -- claim: update ... set owner=?, lease_until=? where next_run_at &lt;= ? and
 * --        (lease_until is null or lease_until &lt; ?) returning ...
 * </pre>
 *
 * @author thevpc
 * @since 1.2.0
 */
public interface NCronStore {

    /**
     * Loads a schedule by id.
     *
     * @param id schedule id
     * @return the schedule or null
     */
    NCronSchedule load(String id);

    /**
     * Creates or replaces a schedule by id.
     *
     * @param schedule schedule to store
     */
    void save(NCronSchedule schedule);

    /**
     * Removes a schedule.
     *
     * @param id schedule id
     * @return true when a schedule was removed
     */
    boolean delete(String id);

    /**
     * Lists all schedules.
     *
     * @return schedules
     */
    List<NCronSchedule> list();

    /**
     * Atomically claims up to {@code limit} schedules due at {@code now}.
     *
     * @param now        current time
     * @param limit      maximum number of schedules to claim
     * @param owner      claimant identity
     * @param leaseUntil claim expiry
     * @return claimed schedules (copies)
     */
    List<NCronSchedule> claimDue(Instant now, int limit, String owner, Instant leaseUntil);

    /**
     * Completes a claimed schedule.
     *
     * @param id        schedule id
     * @param owner     claimant identity
     * @param lastRunAt last run time
     * @param nextRunAt next occurrence, or null to stop scheduling
     * @param result    short result description
     * @return false when the caller no longer owns the claim
     */
    boolean finish(String id, String owner, Instant lastRunAt, Instant nextRunAt, String result);
}
