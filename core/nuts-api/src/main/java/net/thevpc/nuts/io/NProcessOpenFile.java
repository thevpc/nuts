package net.thevpc.nuts.io;

import java.util.Objects;

/** One open file descriptor of a process, as reported by the OS. */
public final class NProcessOpenFile {
    private final String fd;
    private final String target;

    public NProcessOpenFile(String fd, String target) {
        this.fd = fd == null ? "" : fd;
        this.target = target == null ? "" : target;
    }

    public String fd() {
        return fd;
    }

    public String target() {
        return target;
    }

    /** Coarse descriptor kind derived from the symlink target. */
    public String kind() {
        if (target.startsWith("socket:")) {
            return "socket";
        }
        if (target.startsWith("pipe:")) {
            return "pipe";
        }
        if (target.startsWith("anon_inode:")) {
            return "anon";
        }
        if (target.startsWith("/")) {
            return "file";
        }
        return "other";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        NProcessOpenFile that = (NProcessOpenFile) o;
        return Objects.equals(fd, that.fd) && Objects.equals(target, that.target);
    }

    @Override
    public int hashCode() {
        return Objects.hash(fd, target);
    }

    @Override
    public String toString() {
        return fd + " -> " + target;
    }
}
