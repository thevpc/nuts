package net.thevpc.nuts.io;

import java.util.Objects;

/** One socket owned by a process, with decoded local/remote endpoints. */
public final class NProcessSocket {
    private final String protocol;
    private final String localAddress;
    private final String remoteAddress;
    private final String state;
    private final String inode;
    private final String processId;
    private final String processName;

    public NProcessSocket(String protocol, String localAddress, String remoteAddress,
                          String state, String inode) {
        this(protocol, localAddress, remoteAddress, state, inode, "", "");
    }

    public NProcessSocket(String protocol, String localAddress, String remoteAddress,
                          String state, String inode, String processId, String processName) {
        this.protocol = protocol == null ? "" : protocol;
        this.localAddress = localAddress == null ? "" : localAddress;
        this.remoteAddress = remoteAddress == null ? "" : remoteAddress;
        this.state = state == null ? "" : state;
        this.inode = inode == null ? "" : inode;
        this.processId = processId == null ? "" : processId;
        this.processName = processName == null ? "" : processName;
    }

    public String protocol() {
        return protocol;
    }

    public String localAddress() {
        return localAddress;
    }

    public String remoteAddress() {
        return remoteAddress;
    }

    public String state() {
        return state;
    }

    public String inode() {
        return inode;
    }

    /** Owning process id when resolved (system-wide socket scans). */
    public String processId() {
        return processId;
    }

    /** Owning process name/comm when resolved. */
    public String processName() {
        return processName;
    }

    public boolean listening() {
        return "LISTEN".equalsIgnoreCase(state);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        NProcessSocket that = (NProcessSocket) o;
        return Objects.equals(protocol, that.protocol) && Objects.equals(localAddress, that.localAddress)
                && Objects.equals(remoteAddress, that.remoteAddress) && Objects.equals(state, that.state)
                && Objects.equals(inode, that.inode) && Objects.equals(processId, that.processId)
                && Objects.equals(processName, that.processName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(protocol, localAddress, remoteAddress, state, inode, processId, processName);
    }

    @Override
    public String toString() {
        String owner = processId.isEmpty() ? "" : " pid=" + processId;
        return protocol + " " + localAddress + " -> " + remoteAddress + " " + state + owner;
    }
}
