package net.thevpc.nuts.runtime.standalone.concurrent;

import net.thevpc.nuts.concurrent.NAttemptGuard;
import net.thevpc.nuts.concurrent.NAttemptGuardBuilder;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NIllegalArgumentException;

import java.time.Clock;

public class NAttemptGuardBuilderImpl implements NAttemptGuardBuilder {
    private final NAttemptGuardFactoryImpl factory;
    private String id;
    private int maxFailures = 5;
    private NDuration baseLock = NDuration.ofSeconds(30);
    private double multiplier = 2;
    private NDuration maxLock = NDuration.ofHours(1);
    private NDuration failureWindow;
    private Clock clock = Clock.systemUTC();

    public NAttemptGuardBuilderImpl(String id, NAttemptGuardFactoryImpl factory) {
        this.id = id;
        this.factory = factory;
    }

    @Override
    public NAttemptGuardBuilder id(String id) {
        this.id = id;
        return this;
    }

    @Override
    public NAttemptGuardBuilder maxFailures(int maxFailures) {
        this.maxFailures = maxFailures;
        return this;
    }

    @Override
    public NAttemptGuardBuilder baseLock(NDuration baseLock) {
        this.baseLock = baseLock;
        return this;
    }

    @Override
    public NAttemptGuardBuilder multiplier(double multiplier) {
        this.multiplier = multiplier;
        return this;
    }

    @Override
    public NAttemptGuardBuilder maxLock(NDuration maxLock) {
        this.maxLock = maxLock;
        return this;
    }

    @Override
    public NAttemptGuardBuilder failureWindow(NDuration failureWindow) {
        this.failureWindow = failureWindow;
        return this;
    }

    @Override
    public NAttemptGuardBuilder clock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
        return this;
    }

    @Override
    public NAttemptGuard build() {
        if (NBlankable.isBlank(id)) {
            throw new NIllegalArgumentException(NMsg.ofC("missing attempt guard id"));
        }
        if (maxFailures < 1) {
            throw new NIllegalArgumentException(NMsg.ofC("attempt guard %s: maxFailures must be >= 1, got %s", id, maxFailures));
        }
        if (multiplier < 1 || Double.isNaN(multiplier) || Double.isInfinite(multiplier)) {
            throw new NIllegalArgumentException(NMsg.ofC("attempt guard %s: multiplier must be a finite number >= 1, got %s", id, multiplier));
        }
        if (baseLock == null || baseLock.toMillis() <= 0) {
            throw new NIllegalArgumentException(NMsg.ofC("attempt guard %s: baseLock must be a positive duration", id));
        }
        long maxLockMs = maxLock == null ? -1 : maxLock.toMillis();
        if (maxLock != null && maxLockMs < baseLock.toMillis()) {
            throw new NIllegalArgumentException(NMsg.ofC("attempt guard %s: maxLock (%s) must be >= baseLock (%s)", id, maxLock, baseLock));
        }
        long windowMs = failureWindow == null ? -1 : failureWindow.toMillis();
        if (failureWindow != null && windowMs <= 0) {
            throw new NIllegalArgumentException(NMsg.ofC("attempt guard %s: failureWindow must be positive or null", id));
        }
        return new NAttemptGuardImpl(id, factory.store(), maxFailures, baseLock.toMillis(), multiplier, maxLockMs, windowMs, clock);
    }
}
