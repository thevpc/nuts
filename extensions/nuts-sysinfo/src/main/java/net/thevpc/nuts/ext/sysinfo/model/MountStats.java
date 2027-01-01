package net.thevpc.nuts.ext.sysinfo.model;

/** A mounted filesystem with capacity figures. */
public record MountStats(
        String mountPoint,
        String device,
        String fsType,
        long totalBytes,
        long usedBytes,
        long availableBytes,
        String blockDeviceName) {

    public MountStats {
        mountPoint = mountPoint == null ? "" : mountPoint;
        device = device == null ? "" : device;
        fsType = fsType == null ? "" : fsType;
        blockDeviceName = blockDeviceName == null ? "" : blockDeviceName;
    }

    public double usedPercent() {
        if (totalBytes <= 0) {
            return 0;
        }
        return Units.clamp(usedBytes * 100.0 / totalBytes, 0, 100);
    }

    public boolean readOnlyDevice() {
        return device.startsWith("/dev/");
    }
}
