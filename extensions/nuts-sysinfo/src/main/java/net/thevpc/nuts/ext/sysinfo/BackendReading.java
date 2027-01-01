package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.CpuStats;
import net.thevpc.nuts.ext.sysinfo.model.MemoryStats;
import net.thevpc.nuts.ext.sysinfo.model.NetInterfaceStats;
import net.thevpc.nuts.ext.sysinfo.model.StorageStats;

import java.util.List;

/** Mutable-friendly carrier returned by a platform backend for a single tick. */
public record BackendReading(
        long uptimeSeconds,
        CpuStats cpu,
        MemoryStats memory,
        List<NetInterfaceStats> networks,
        StorageStats storage) {

    public BackendReading {
        networks = networks == null ? List.of() : List.copyOf(networks);
        storage = storage == null ? StorageStats.empty() : storage;
    }
}
