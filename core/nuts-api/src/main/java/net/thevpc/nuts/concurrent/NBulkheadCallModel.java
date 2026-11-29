package net.thevpc.nuts.concurrent;

import net.thevpc.nuts.util.NGetter;

import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.*;

import java.util.Objects;

/**
 * Represents the configuration and runtime metadata of a bulkhead-protected call.
 * A bulkhead call model defines concurrency limits and permit expiry rules,
 * allowing the system to restrict the number of concurrent invocations of a given task.
 *
 * @since 0.8.8
 */
public class NBulkheadCallModel implements Cloneable, NCopiable {
    /**
     * Identifier of the bulkhead call.
     */
    private String id;

    /**
     * Optimistic-concurrency version maintained by the store (0 = never stored / legacy row).
     *
     * @since 1.2.0
     */
    private long version;

    /**
     * Maximum number of concurrent executions allowed within this bulkhead.
     */
    private int maxConcurrent;

    /**
     * Duration after which a permit is considered expired.
     * Default value is 5 minutes for persistent backends.
     */
    private NDuration permitExpiry = NDuration.ofMinutes(5); // default for persistent backends


    /**
     * Original caller task associated with this model.
     */
    private NCallable<?> caller;

    /**
     * Creates an empty bulkhead call model.
     */
    /**
     * Permits currently held, written by a store-backed bulkhead backend (one entry per live
     * permit, with its lease). Opaque encoded text so every store can keep it as is; null when
     * nobody holds a permit or when the backend is node-local.
     *
     * @since 1.2.0
     */
    private String permits;

    public NBulkheadCallModel() {
    }

    /**
     * Creates a bulkhead call model with the given identifier.
     *
     * @param id bulkhead identifier
     */
    public NBulkheadCallModel(String id) {
        this.id = id;
    }

    /**
     * Returns the identifier of this bulkhead call.
     *
     * @return bulkhead identifier
     */
    @NGetter
    public String id() {
        return id;
    }

    /**
     * Sets the identifier for this bulkhead call.
     *
     * @param id bulkhead identifier
     * @return this instance for chaining
     */
    @NSetter
    public NBulkheadCallModel id(String id) {
        this.id = id;
        return this;
    }


    /**
     * Returns the permit expiry duration.
     *
     * @return expiry duration
     */
    @NGetter
    public NDuration permitExpiry() {
        return permitExpiry;
    }

    /**
     * Sets the permit expiry duration.
     *
     * @param permitExpiry expiry duration
     * @return this instance for chaining
     */
    @NSetter
    public NBulkheadCallModel permitExpiry(NDuration permitExpiry) {
        this.permitExpiry = permitExpiry;
        return this;
    }

    /**
     * Returns the maximum number of concurrent executions allowed.
     *
     * @return maximum concurrent calls
     */
    @NGetter
    public int maxConcurrent() {
        return maxConcurrent;
    }

    /**
     * Sets the maximum number of concurrent executions allowed.
     *
     * @param maxConcurrent concurrency limit
     * @return this instance for chaining
     */
    @NSetter
    public NBulkheadCallModel maxConcurrent(int maxConcurrent) {
        this.maxConcurrent = maxConcurrent;
        return this;
    }

    /**
     * Returns the original caller task associated with this model.
     *
     * @return associated callable
     */
    @NGetter
    public NCallable<?> caller() {
        return caller;
    }

    /**
     * Sets the caller task associated with this model.
     *
     * @param caller callable task
     * @return this instance for chaining
     */
    @NSetter
    public NBulkheadCallModel caller(NCallable<?> caller) {
        this.caller = caller;
        return this;
    }

    /**
     * Creates a deep copy of this model.
     *
     * @return copied model
     */
    /**
     * @return opaque encoding of the permits currently held (store-backed backend), or null
     * @since 1.2.0
     */
    @NGetter
    public String permits() {
        return permits;
    }

    /**
     * @param permits opaque encoding of the permits currently held
     * @return this
     * @since 1.2.0
     */
    @NSetter
    public NBulkheadCallModel permits(String permits) {
        this.permits = permits;
        return this;
    }

    public NBulkheadCallModel copy() {
        return clone();
    }

    /**
     * Clones this model.
     *
     * @return cloned model
     */
    protected NBulkheadCallModel clone() {
        try {
            return (NBulkheadCallModel) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new NUnexpectedException(NMsg.ofC("clone unsupported for %s", getClass()), e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        NBulkheadCallModel that = (NBulkheadCallModel) o;
        return maxConcurrent == that.maxConcurrent && Objects.equals(id, that.id) && Objects.equals(permitExpiry, that.permitExpiry) && Objects.equals(caller, that.caller);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, maxConcurrent, permitExpiry, caller);
    }

    @Override
    public String toString() {
        return NToStringBuilder.of(this).omitBlanks(true)
                .add("id", id)
                .add("maxConcurrent", maxConcurrent)
                .add("permitExpiry", permitExpiry)
                .add("caller", caller)
                .build();
    }

    /**
     * @param version optimistic-concurrency version (set by the store on load)
     * @return this
     * @since 1.2.0
     */
    public NBulkheadCallModel version(long version) {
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
