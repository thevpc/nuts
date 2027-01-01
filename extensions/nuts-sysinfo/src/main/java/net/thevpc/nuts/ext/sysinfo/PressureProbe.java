package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.PressureStats;

/** Reusable platform pressure-stall (PSI) sampler. */
public interface PressureProbe {
    PressureStats sample();

    static PressureProbe empty() {
        return PressureStats::empty;
    }
}
