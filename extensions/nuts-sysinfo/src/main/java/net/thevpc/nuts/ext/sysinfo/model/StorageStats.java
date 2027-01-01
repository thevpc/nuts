package net.thevpc.nuts.ext.sysinfo.model;

import java.util.List;

/** Aggregated disk throughput, block devices and mounted filesystems. */
public record StorageStats(
        List<BlockDeviceStats> blockDevices,
        List<MountStats> mounts,
        double totalReadBytesPerSec,
        double totalWriteBytesPerSec) {

    public StorageStats {
        blockDevices = blockDevices == null ? List.of() : List.copyOf(blockDevices);
        mounts = mounts == null ? List.of() : List.copyOf(mounts);
    }

    public boolean hasBlockDevices() {
        return !blockDevices.isEmpty();
    }

    public long totalMountBytes() {
        long t = 0;
        for (MountStats m : mounts) {
            t += Math.max(0, m.totalBytes());
        }
        return t;
    }

    public long usedMountBytes() {
        long t = 0;
        for (MountStats m : mounts) {
            t += Math.max(0, m.usedBytes());
        }
        return t;
    }

    public static StorageStats empty() {
        return new StorageStats(List.of(), List.of(), 0, 0);
    }
}
