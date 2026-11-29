package net.thevpc.nuts.concurrent;

import net.thevpc.nuts.util.NGetter;

import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.*;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Represents a once value that can be cached or computed on demand.
 * <p>
 * This model holds the actual value, an optional error state, and a supplier
 * to lazily recompute the value if needed. It supports cloning and copying.
 *
 * @since 0.8.6
 */
public class NOnceValueModel implements Cloneable, NCopiable {

    /**
     * Unique identifier for this once value.
     */
    private String id;

    /**
     * Optimistic-concurrency version maintained by the store (0 = never stored / legacy row).
     *
     * @since 1.2.0
     */
    private long version;

    /**
     * Execution lease: id of the node/instance currently executing (computing, running,
     * refreshing) this entry, or null. Written through compare-and-save so that exactly one
     * node executes; another node may take over once {@link #leaseUntil()} has passed.
     *
     * @since 1.2.0
     */
    private String owner;
    /**
     * Execution lease deadline (epoch millis), 0 when none.
     *
     * @since 1.2.0
     */
    private long leaseUntil;
    /**
     * Current value held by this once value.
     */
    private Object value;
    /**
     * Throwable associated with a failed computation of the value.
     */
    private Throwable error;

    /**
     * True if the value is in an error state, false if valid, null if unknown.
     */
    private Boolean errorState;

    /**
     * Supplier to lazily compute the value when needed.
     */
    private Supplier<?> supplier;

    /**
     * N once value model.
     *
     * @return n once value model result
     */
    public NOnceValueModel() {
    }

    /**
     * Creates a new once value model with the given id and supplier.
     *
     * @param id       unique identifier
     * @param supplier supplier to compute the value
     */
    public NOnceValueModel(String id, Supplier<?> supplier) {
        this.id = id;
        this.supplier = supplier;
    }

    /**
     * Supplier.
     *
     * @return supplier result
     */
    public Supplier<?> supplier() {
        return supplier;
    }

    /**
     * Supplier.
     *
     * @param supplier supplier
     * @return supplier result
     */
    public NOnceValueModel supplier(Supplier<?> supplier) {
        this.supplier = supplier;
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
    public NOnceValueModel id(String id) {
        this.id = id;
        return this;
    }

    /**
     * Value.
     *
     * @return value result
     */
    @NGetter
    public Object value() {
        return value;
    }

    /**
     * Value.
     *
     * @param value value
     * @return value result
     */
    @NSetter
    public NOnceValueModel value(Object value) {
        this.value = value;
        return this;
    }

    /**
     * Error.
     *
     * @return error result
     */
    @NGetter
    public Throwable error() {
        return error;
    }

    /**
     * Error.
     *
     * @param throwable throwable
     * @return error result
     */
    @NSetter
    public NOnceValueModel error(Throwable throwable) {
        this.error = throwable;
        return this;
    }

    /**
     * Error state.
     *
     * @return error state result
     */
    @NGetter
    public Boolean errorState() {
        return errorState;
    }

    /**
     * Error state.
     *
     * @param errorState error state
     * @return error state result
     */
    @NSetter
    public NOnceValueModel errorState(Boolean errorState) {
        this.errorState = errorState;
        return this;
    }

    /**
     * Returns a copy of this model.
     *
     * @return a cloned instance
     */
    public NOnceValueModel copy() {
        return clone();
    }

    /**
     * Clone.
     *
     * @return clone result
     */
    protected NOnceValueModel clone() {
        try {
            return (NOnceValueModel) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new NUnexpectedException(NMsg.ofC("clone unsupported for %s", getClass()), e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        NOnceValueModel that = (NOnceValueModel) o;
        return Objects.equals(id, that.id) && Objects.equals(value, that.value) && Objects.equals(error, that.error) && Objects.equals(errorState, that.errorState) && Objects.equals(supplier, that.supplier);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, value, error, errorState, supplier);
    }


    @Override
    public String toString() {
        return NToStringBuilder.of(this).omitBlanks(true).omitProcessingSuppliers(true)
                .add("id", id)
                .add("value", value)
                .add("error", error)
                .add("errorState", errorState)
                .add("supplier", supplier)
                .build();
    }

    /**
     * @param version optimistic-concurrency version (set by the store on load)
     * @return this
     * @since 1.2.0
     */
    public NOnceValueModel version(long version) {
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

    /**
     * @param owner execution lease owner, null when none
     * @return this
     * @since 1.2.0
     */
    public NOnceValueModel owner(String owner) {
        this.owner = owner;
        return this;
    }

    /**
     * @return execution lease owner, null when none
     * @since 1.2.0
     */
    @NGetter
    public String owner() {
        return owner;
    }

    /**
     * @param leaseUntil execution lease deadline (epoch millis), 0 when none
     * @return this
     * @since 1.2.0
     */
    public NOnceValueModel leaseUntil(long leaseUntil) {
        this.leaseUntil = leaseUntil;
        return this;
    }

    /**
     * @return execution lease deadline (epoch millis), 0 when none
     * @since 1.2.0
     */
    @NGetter
    public long leaseUntil() {
        return leaseUntil;
    }
}
