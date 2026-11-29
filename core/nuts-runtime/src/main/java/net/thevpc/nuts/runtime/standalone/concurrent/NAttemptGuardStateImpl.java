package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NAttemptGuardState;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.NToStringBuilder;

import java.time.Instant;

class NAttemptGuardStateImpl implements NAttemptGuardState {
    private final String id;
    private final int failures;
    private final int level;
    private final long lockedUntil;
    private final long now;

    NAttemptGuardStateImpl(String id, int failures, int level, long lockedUntil, long now) {
        this.id = id;
        this.failures = failures;
        this.level = level;
        this.lockedUntil = lockedUntil;
        this.now = now;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public boolean locked() {
        return lockedUntil > now;
    }

    @Override
    public NDuration retryAfter() {
        return locked() ? NDuration.ofMillis(lockedUntil - now) : null;
    }

    @Override
    public int failures() {
        return failures;
    }

    @Override
    public Instant lockedUntil() {
        return locked() ? Instant.ofEpochMilli(lockedUntil) : null;
    }

    @Override
    public int level() {
        return level;
    }

    @Override
    public String toString() {
        return NToStringBuilder.of(this).omitBlanks(true)
                .add("id", id)
                .add("locked", locked())
                .add("failures", failures)
                .add("level", level)
                .add("retryAfter", retryAfter())
                .build();
    }
}
