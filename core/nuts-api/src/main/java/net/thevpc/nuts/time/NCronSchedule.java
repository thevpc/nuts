package net.thevpc.nuts.time;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * One cron schedule as persisted by an {@link NCronStore}.
 * <p>
 * Only simple values are used so that any backend (a JSON file, a SQL table, a
 * distributed cache) can store it without depending on nuts types. A schedule
 * is identified by {@link #id()} and bound to a handler by {@link #name()};
 * {@link #payload()} is an opaque string handed to the handler.
 * <p>
 * The {@link #owner()} and {@link #leaseUntil()} fields implement the claim
 * protocol described on {@link NCronStore}; {@link #version()} is an
 * optimistic concurrency counter for stores that need one.
 *
 * @author thevpc
 * @since 1.2.0
 */
public class NCronSchedule implements Serializable, Cloneable {

    private String id;
    private String name;
    private String expression;
    private boolean enabled = true;
    private String payload;
    private Instant nextRunAt;
    private Instant lastRunAt;
    private String lastResult;
    private String owner;
    private Instant leaseUntil;
    private long version;

    public String id() {
        return id;
    }

    /**
     * Sets the unique identifier of this schedule.
     *
     * @param id identifier
     * @return this
     */
    public NCronSchedule id(String id) {
        this.id = id;
        return this;
    }

    public String name() {
        return name;
    }

    /**
     * Sets the handler name. Schedules sharing a name share a handler.
     *
     * @param name handler name
     * @return this
     */
    public NCronSchedule name(String name) {
        this.name = name;
        return this;
    }

    public String expression() {
        return expression;
    }

    /**
     * Sets the cron expression (see {@link NCron}).
     *
     * @param expression cron expression
     * @return this
     */
    public NCronSchedule expression(String expression) {
        this.expression = expression;
        return this;
    }

    public boolean enabled() {
        return enabled;
    }

    public NCronSchedule enabled(boolean enabled) {
        this.enabled = enabled;
        return this;
    }

    public String payload() {
        return payload;
    }

    public NCronSchedule payload(String payload) {
        this.payload = payload;
        return this;
    }

    public Instant nextRunAt() {
        return nextRunAt;
    }

    public NCronSchedule nextRunAt(Instant nextRunAt) {
        this.nextRunAt = nextRunAt;
        return this;
    }

    public Instant lastRunAt() {
        return lastRunAt;
    }

    public NCronSchedule lastRunAt(Instant lastRunAt) {
        this.lastRunAt = lastRunAt;
        return this;
    }

    public String lastResult() {
        return lastResult;
    }

    public NCronSchedule lastResult(String lastResult) {
        this.lastResult = lastResult;
        return this;
    }

    public String owner() {
        return owner;
    }

    public NCronSchedule owner(String owner) {
        this.owner = owner;
        return this;
    }

    public Instant leaseUntil() {
        return leaseUntil;
    }

    public NCronSchedule leaseUntil(Instant leaseUntil) {
        this.leaseUntil = leaseUntil;
        return this;
    }

    public long version() {
        return version;
    }

    public NCronSchedule version(long version) {
        this.version = version;
        return this;
    }

    public NCronSchedule copy() {
        try {
            return (NCronSchedule) super.clone();
        } catch (CloneNotSupportedException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Override
    public NCronSchedule clone() {
        return copy();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof NCronSchedule)) {
            return false;
        }
        NCronSchedule that = (NCronSchedule) o;
        return Objects.equals(id, that.id)
                && Objects.equals(name, that.name)
                && Objects.equals(expression, that.expression)
                && enabled == that.enabled
                && Objects.equals(payload, that.payload)
                && Objects.equals(nextRunAt, that.nextRunAt)
                && Objects.equals(lastRunAt, that.lastRunAt)
                && Objects.equals(lastResult, that.lastResult)
                && Objects.equals(owner, that.owner)
                && Objects.equals(leaseUntil, that.leaseUntil)
                && version == that.version;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, expression, enabled, payload, nextRunAt,
                lastRunAt, lastResult, owner, leaseUntil, version);
    }

    @Override
    public String toString() {
        return "NCronSchedule{id='" + id + "', name='" + name + "', expression='" + expression
                + "', enabled=" + enabled + ", nextRunAt=" + nextRunAt
                + ", lastRunAt=" + lastRunAt + ", lastResult='" + lastResult + "'}";
    }
}
