package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.SystemInfo;

/** Platform sensor backend. One instance is owned by the monitor sampler thread. */
public interface MonitorBackend {
    String id();

    String label();

    SystemInfo info();

    /** Takes one reading. The first call normally establishes counter baselines. */
    BackendReading sample();

    /** Drops counter baselines so the next reading starts fresh (after pause/resume). */
    default void reset() {
    }
}
