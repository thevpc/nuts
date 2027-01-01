package net.thevpc.nuts.platform;

import java.util.Objects;

/** Mounted filesystem inventory fact exposed by {@link NEnv}. */
public class NFileSystemInfo {
    private final String mountPoint;
    private final String device;
    private final String fsType;
    private final long totalBytes;
    private final long usedBytes;
    private final long availableBytes;
    private final boolean readOnly;
    private final boolean removable;

    public NFileSystemInfo(String mountPoint, String device, String fsType, long totalBytes,
                           long usedBytes, long availableBytes, boolean readOnly, boolean removable) {
        this.mountPoint = mountPoint == null ? "" : mountPoint;
        this.device = device == null ? "" : device;
        this.fsType = fsType == null ? "" : fsType;
        this.totalBytes = Math.max(0, totalBytes);
        this.usedBytes = Math.max(0, usedBytes);
        this.availableBytes = Math.max(0, availableBytes);
        this.readOnly = readOnly;
        this.removable = removable;
    }

    public String mountPoint() {
        return mountPoint;
    }

    public String device() {
        return device;
    }

    public String fsType() {
        return fsType;
    }

    public long totalBytes() {
        return totalBytes;
    }

    public long usedBytes() {
        return usedBytes;
    }

    public long availableBytes() {
        return availableBytes;
    }

    public boolean readOnly() {
        return readOnly;
    }

    public boolean removable() {
        return removable;
    }

    public double usedPercent() {
        return totalBytes <= 0 ? 0 : Math.max(0, Math.min(100, usedBytes * 100.0 / totalBytes));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        NFileSystemInfo that = (NFileSystemInfo) o;
        return totalBytes == that.totalBytes && usedBytes == that.usedBytes
                && availableBytes == that.availableBytes && readOnly == that.readOnly
                && removable == that.removable && Objects.equals(mountPoint, that.mountPoint)
                && Objects.equals(device, that.device) && Objects.equals(fsType, that.fsType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(mountPoint, device, fsType, totalBytes, usedBytes, availableBytes, readOnly, removable);
    }
}
