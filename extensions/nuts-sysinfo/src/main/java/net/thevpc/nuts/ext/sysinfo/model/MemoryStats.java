package net.thevpc.nuts.ext.sysinfo.model;

/** Physical memory and swap counters, all in bytes. */
public record MemoryStats(
        long totalBytes,
        long usedBytes,
        long availableBytes,
        long freeBytes,
        long cachedBytes,
        long buffersBytes,
        long swapTotalBytes,
        long swapUsedBytes,
        long swapFreeBytes) {

    public double usedPercent() {
        return totalBytes <= 0 ? 0 : Units.clamp(usedBytes * 100.0 / totalBytes, 0, 100);
    }

    public double cachedPercent() {
        return totalBytes <= 0 ? 0 : Units.clamp(cachedBytes * 100.0 / totalBytes, 0, 100);
    }

    public double swapUsedPercent() {
        return swapTotalBytes <= 0 ? 0 : Units.clamp(swapUsedBytes * 100.0 / swapTotalBytes, 0, 100);
    }

    public boolean hasSwap() {
        return swapTotalBytes > 0;
    }

    public static MemoryStats empty() {
        return new MemoryStats(0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
