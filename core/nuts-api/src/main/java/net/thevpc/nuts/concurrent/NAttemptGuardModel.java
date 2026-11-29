package net.thevpc.nuts.concurrent;

import net.thevpc.nuts.elem.NDescribable;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NTupleElementBuilder;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NCopiable;
import net.thevpc.nuts.util.NGetter;
import net.thevpc.nuts.util.NToStringBuilder;
import net.thevpc.nuts.util.NUnexpectedException;

import java.io.Serializable;
import java.util.Objects;

/**
 * Persisted state of an {@link NAttemptGuard}: the consecutive failure count, the lock
 * escalation level and the current lock deadline. The configuration (max failures, lock
 * durations...) is not stored: it belongs to the {@link NAttemptGuardBuilder} so that a
 * configuration change applies at once to existing state.
 * <p>
 * All times are epoch milliseconds, 0 meaning "none".
 *
 * @since 1.2.0
 */
public class NAttemptGuardModel implements Serializable, NDescribable, NCopiable, Cloneable {
    private String id;
    private long lastAccess;
    /**
     * consecutive failures since the last success, lock expiry or window expiry
     */
    private int failures;
    /**
     * number of locks applied so far (exponent of the backoff)
     */
    private int level;
    private long lockedUntil;
    private long lastFailureAt;
    /**
     * optimistic-concurrency version, maintained by the store
     */
    private long version;

    public NAttemptGuardModel() {
        this.id = "";
    }

    public NAttemptGuardModel(String id) {
        this.id = id == null ? "" : id;
    }

    public NAttemptGuardModel id(String id) {
        this.id = id == null ? "" : id;
        return this;
    }

    public NAttemptGuardModel lastAccess(long lastAccess) {
        this.lastAccess = lastAccess;
        return this;
    }

    public NAttemptGuardModel failures(int failures) {
        this.failures = failures;
        return this;
    }

    public NAttemptGuardModel level(int level) {
        this.level = level;
        return this;
    }

    public NAttemptGuardModel lockedUntil(long lockedUntil) {
        this.lockedUntil = lockedUntil;
        return this;
    }

    public NAttemptGuardModel lastFailureAt(long lastFailureAt) {
        this.lastFailureAt = lastFailureAt;
        return this;
    }

    public NAttemptGuardModel version(long version) {
        this.version = version;
        return this;
    }

    @NGetter
    public String id() {
        return id;
    }

    @NGetter
    public long lastAccess() {
        return lastAccess;
    }

    @NGetter
    public int failures() {
        return failures;
    }

    @NGetter
    public int level() {
        return level;
    }

    @NGetter
    public long lockedUntil() {
        return lockedUntil;
    }

    @NGetter
    public long lastFailureAt() {
        return lastFailureAt;
    }

    @NGetter
    public long version() {
        return version;
    }

    @Override
    public NAttemptGuardModel copy() {
        return clone();
    }

    @Override
    protected NAttemptGuardModel clone() {
        try {
            return (NAttemptGuardModel) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new NUnexpectedException(NMsg.ofC("clone unsupported for %s", getClass()), e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        NAttemptGuardModel that = (NAttemptGuardModel) o;
        return lastAccess == that.lastAccess && failures == that.failures && level == that.level
                && lockedUntil == that.lockedUntil && lastFailureAt == that.lastFailureAt
                && version == that.version && Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, lastAccess, failures, level, lockedUntil, lastFailureAt, version);
    }

    @Override
    public String toString() {
        return NToStringBuilder.of(this).omitBlanks(true)
                .add("id", id)
                .add("lastAccess", lastAccess)
                .add("failures", failures)
                .add("level", level)
                .add("lockedUntil", lockedUntil)
                .add("lastFailureAt", lastFailureAt)
                .add("version", version)
                .build();
    }

    @Override
    public NElement describe() {
        NTupleElementBuilder b = NElement.ofTupleBuilder("AttemptGuard")
                .add("id", id);
        if (lastAccess > 0) {
            b.add("lastAccess", lastAccess);
        }
        b.add("failures", failures);
        b.add("level", level);
        if (lockedUntil > 0) {
            b.add("lockedUntil", lockedUntil);
        }
        if (lastFailureAt > 0) {
            b.add("lastFailureAt", lastFailureAt);
        }
        if (version > 0) {
            b.add("version", version);
        }
        return b.build();
    }
}
