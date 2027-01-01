package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.HardwareSensor;

import java.util.Collections;
import java.util.List;

/** Reusable platform hardware-sensor sampler. Implementations must be thread-safe or per-caller. */
public interface HardwareSensorProbe {
    List<HardwareSensor> sample();

    static HardwareSensorProbe empty() {
        return Collections::emptyList;
    }
}
