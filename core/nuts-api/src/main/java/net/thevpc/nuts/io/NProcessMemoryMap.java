package net.thevpc.nuts.io;

import java.util.Objects;

/** One line of a process memory map ({@code /proc/<pid>/maps}). */
public final class NProcessMemoryMap {
    private final String address;
    private final String permissions;
    private final String offset;
    private final String device;
    private final String inode;
    private final String path;

    public NProcessMemoryMap(String address, String permissions, String offset,
                             String device, String inode, String path) {
        this.address = address == null ? "" : address;
        this.permissions = permissions == null ? "" : permissions;
        this.offset = offset == null ? "" : offset;
        this.device = device == null ? "" : device;
        this.inode = inode == null ? "" : inode;
        this.path = path == null ? "" : path;
    }

    public String address() {
        return address;
    }

    public String permissions() {
        return permissions;
    }

    public String offset() {
        return offset;
    }

    public String device() {
        return device;
    }

    public String inode() {
        return inode;
    }

    public String path() {
        return path;
    }

    public boolean readable() {
        return permissions.contains("r");
    }

    public boolean writable() {
        return permissions.contains("w");
    }

    public boolean executable() {
        return permissions.contains("x");
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        NProcessMemoryMap that = (NProcessMemoryMap) o;
        return Objects.equals(address, that.address) && Objects.equals(permissions, that.permissions)
                && Objects.equals(offset, that.offset) && Objects.equals(device, that.device)
                && Objects.equals(inode, that.inode) && Objects.equals(path, that.path);
    }

    @Override
    public int hashCode() {
        return Objects.hash(address, permissions, offset, device, inode, path);
    }

    @Override
    public String toString() {
        return address + " " + permissions + " " + offset + " " + device + " " + inode
                + (path.isEmpty() ? "" : " " + path);
    }
}
