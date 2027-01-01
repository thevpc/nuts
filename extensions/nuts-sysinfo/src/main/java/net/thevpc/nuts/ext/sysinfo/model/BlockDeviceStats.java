package net.thevpc.nuts.ext.sysinfo.model;

/** Throughput/IOPS/activity for a whole block device. */
public record BlockDeviceStats(
        String name,
        double readBytesPerSec,
        double writeBytesPerSec,
        double utilizationPercent,
        double readIops,
        double writeIops,
        long totalReadBytes,
        long totalWrittenBytes) {

    public double totalRateBytesPerSec() {
        return readBytesPerSec + writeBytesPerSec;
    }
}
