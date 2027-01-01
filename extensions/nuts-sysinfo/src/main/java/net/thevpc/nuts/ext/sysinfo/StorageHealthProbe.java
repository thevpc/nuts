package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.StorageHealth;

import java.util.Collections;
import java.util.List;

/** Reusable block-device identity and SMART health sampler. */
public interface StorageHealthProbe {
    List<StorageHealth> sample();

    static StorageHealthProbe empty() {
        return Collections::emptyList;
    }
}
