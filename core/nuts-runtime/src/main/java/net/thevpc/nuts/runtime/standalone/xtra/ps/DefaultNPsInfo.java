package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.io.NPsInfo;
import net.thevpc.nuts.io.NpsStatus;
import net.thevpc.nuts.io.NpsType;
import net.thevpc.nuts.util.NLiteral;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;

public class DefaultNPsInfo implements NPsInfo {
    private final String id;
    private final String parentPid;
    private final String name;
    private final String user;
    private final String title;
    private final String cmdLine;
    private final NpsStatus status;
    private final Set<String> statusFlags;
    private final double percentCpu;
    private final double percentMem;
    private final long virtualMemorySize;
    private final long residentSetSize;
    private final String terminal;
    private final String[] cmdLineArgs;
    private final Instant startTime;
    private final long time;
    private final NpsType type;
    private final long networkReceivedBytes;
    private final long networkSentBytes;
    private final long gpuMemoryBytes;
    private final String cgroupPath;
    private final String systemdUnit;
    private final String containerRuntime;
    private final String containerId;
    private final net.thevpc.nuts.io.NJavaProcessInfo javaProcess;
    private final long diskReadBytes;
    private final long diskWriteBytes;
    private final int priority;
    private final int niceValue;
    private final int threadCount;
    private final String executablePath;
    private final String workingDirectory;

    public DefaultNPsInfo(String id, String name, String user, String title, String cmdLine, String[] cmdLineArgs,
                          NpsStatus status, NpsType type, Set<String> statusFlags, double percentCpu, double percentMem,
                          long virtualMemorySize, long residentSetSize, String terminal, Instant startTime, long time) {
        this(id, "", name, user, title, cmdLine, cmdLineArgs, status, type, statusFlags, percentCpu, percentMem,
                virtualMemorySize, residentSetSize, terminal, startTime, time, -1, -1, -1, "", "", "", "", null,
                -1, -1, -1, -1, -1, "", "");
    }

    public DefaultNPsInfo(String id, String parentPid, String name, String user, String title, String cmdLine,
                          String[] cmdLineArgs, NpsStatus status, NpsType type, Set<String> statusFlags,
                          double percentCpu, double percentMem, long virtualMemorySize, long residentSetSize,
                          String terminal, Instant startTime, long time, long networkReceivedBytes,
                          long networkSentBytes) {
        this(id, parentPid, name, user, title, cmdLine, cmdLineArgs, status, type, statusFlags, percentCpu, percentMem,
                virtualMemorySize, residentSetSize, terminal, startTime, time, networkReceivedBytes,
                networkSentBytes, -1, "", "", "", "", null,
                -1, -1, -1, -1, -1, "", "");
    }

    public DefaultNPsInfo(String id, String parentPid, String name, String user, String title, String cmdLine,
                          String[] cmdLineArgs, NpsStatus status, NpsType type, Set<String> statusFlags,
                          double percentCpu, double percentMem, long virtualMemorySize, long residentSetSize,
                          String terminal, Instant startTime, long time, long networkReceivedBytes,
                          long networkSentBytes, long gpuMemoryBytes) {
        this(id, parentPid, name, user, title, cmdLine, cmdLineArgs, status, type, statusFlags, percentCpu,
                percentMem, virtualMemorySize, residentSetSize, terminal, startTime, time, networkReceivedBytes,
                networkSentBytes, gpuMemoryBytes, "", "", "", "", null,
                -1, -1, -1, -1, -1, "", "");
    }

    public DefaultNPsInfo(String id, String parentPid, String name, String user, String title, String cmdLine,
                          String[] cmdLineArgs, NpsStatus status, NpsType type, Set<String> statusFlags,
                          double percentCpu, double percentMem, long virtualMemorySize, long residentSetSize,
                          String terminal, Instant startTime, long time, long networkReceivedBytes,
                          long networkSentBytes, long gpuMemoryBytes, String cgroupPath, String systemdUnit,
                          String containerRuntime, String containerId,
                          net.thevpc.nuts.io.NJavaProcessInfo javaProcess,
                          long diskReadBytes, long diskWriteBytes, int priority, int niceValue,
                          int threadCount, String executablePath, String workingDirectory) {
        this.id = id;
        this.parentPid = parentPid == null ? "" : parentPid;
        this.name = name;
        this.user = user;
        this.title = title;
        this.cmdLine = cmdLine;
        this.percentCpu = percentCpu;
        this.percentMem = percentMem;
        this.virtualMemorySize = virtualMemorySize;
        this.residentSetSize = residentSetSize;
        this.terminal = terminal;
        this.cmdLineArgs = cmdLineArgs;
        this.startTime = startTime;
        this.time = time;
        this.status = status;
        this.statusFlags = statusFlags;
        this.type = type;
        this.networkReceivedBytes = networkReceivedBytes;
        this.networkSentBytes = networkSentBytes;
        this.gpuMemoryBytes = gpuMemoryBytes;
        this.cgroupPath = cgroupPath == null ? "" : cgroupPath;
        this.systemdUnit = systemdUnit == null ? "" : systemdUnit;
        this.containerRuntime = containerRuntime == null ? "" : containerRuntime;
        this.containerId = containerId == null ? "" : containerId;
        this.javaProcess = javaProcess;
        this.diskReadBytes = diskReadBytes;
        this.diskWriteBytes = diskWriteBytes;
        this.priority = priority;
        this.niceValue = niceValue;
        this.threadCount = threadCount;
        this.executablePath = executablePath == null ? "" : executablePath;
        this.workingDirectory = workingDirectory == null ? "" : workingDirectory;
    }

    public NpsType type() {
        return type;
    }

    @Override
    public NpsStatus status() {
        return status;
    }

    @Override
    public Set<String> statusFlags() {
        return statusFlags;
    }

    @Override
    public String pid() {
        return id;
    }

    @Override
    public String parentPid() {
        return parentPid;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String title() {
        return title;
    }

    @Override
    public String cmdLine() {
        return cmdLine;
    }

    @Override
    public String[] cmdLineArgs() {
        return cmdLineArgs;
    }

    @Override
    public String user() {
        return user;
    }

    @Override
    public double percentCpu() {
        return percentCpu;
    }

    @Override
    public double percentMem() {
        return percentMem;
    }

    @Override
    public long virtualMemorySize() {
        return virtualMemorySize;
    }

    @Override
    public long residentSetSize() {
        return residentSetSize;
    }

    @Override
    public String terminal() {
        return terminal;
    }

    @Override
    public Instant startTime() {
        return startTime;
    }

    @Override
    public long time() {
        return time;
    }

    @Override
    public long networkReceivedBytes() {
        return networkReceivedBytes;
    }

    @Override
    public long networkSentBytes() {
        return networkSentBytes;
    }

    @Override
    public long gpuMemoryBytes() {
        return gpuMemoryBytes;
    }

    @Override
    public String toString() {
        return "NPsInfo{" +
                "id=" + NLiteral.of(id).toStringLiteral() +
                ", parentPid=" + NLiteral.of(parentPid).toStringLiteral() +
                ", name=" + NLiteral.of(name).toStringLiteral() +
                ", user=" + NLiteral.of(user).toStringLiteral() +
                ", title=" + NLiteral.of(title).toStringLiteral() +
                ", cmdLine=" + NLiteral.of(cmdLine).toStringLiteral() +
                ", type=" + type +
                ", status=" + status +
                ", flags=" + statusFlags +
                ", percentCpu=" + percentCpu +
                ", percentMem=" + percentMem +
                ", virtualMemorySize=" + virtualMemorySize +
                ", residentSetSize=" + residentSetSize +
                ", terminal=" + NLiteral.of(terminal).toStringLiteral() +
                ", cmdLineArgs=" + Arrays.toString(cmdLineArgs) +
                ", startTime=" + startTime +
                ", time=" + time +
                ", networkReceivedBytes=" + networkReceivedBytes +
                ", networkSentBytes=" + networkSentBytes +
                ", gpuMemoryBytes=" + gpuMemoryBytes +
                '}';
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        DefaultNPsInfo that = (DefaultNPsInfo) o;
        return Double.compare(percentCpu, that.percentCpu) == 0
                && Double.compare(percentMem, that.percentMem) == 0
                && virtualMemorySize == that.virtualMemorySize
                && residentSetSize == that.residentSetSize
                && time == that.time
                && networkReceivedBytes == that.networkReceivedBytes
                && networkSentBytes == that.networkSentBytes
                && gpuMemoryBytes == that.gpuMemoryBytes
                && Objects.equals(id, that.id)
                && Objects.equals(parentPid, that.parentPid)
                && Objects.equals(name, that.name)
                && Objects.equals(user, that.user)
                && Objects.equals(title, that.title)
                && Objects.equals(cmdLine, that.cmdLine)
                && status == that.status
                && type == that.type
                && Objects.equals(statusFlags, that.statusFlags)
                && Objects.equals(terminal, that.terminal)
                && Objects.deepEquals(cmdLineArgs, that.cmdLineArgs)
                && Objects.equals(startTime, that.startTime);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, parentPid, name, user, title, cmdLine, status, type, statusFlags, percentCpu,
                percentMem, virtualMemorySize, residentSetSize, terminal, Arrays.hashCode(cmdLineArgs), startTime,
                time, networkReceivedBytes, networkSentBytes, gpuMemoryBytes);
    }

    @Override
    public String cgroupPath() {
        return cgroupPath;
    }

    @Override
    public String systemdUnit() {
        return systemdUnit;
    }

    @Override
    public String containerRuntime() {
        return containerRuntime;
    }

    @Override
    public String containerId() {
        return containerId;
    }

    @Override
    public net.thevpc.nuts.io.NJavaProcessInfo javaProcess() {
        return javaProcess;
    }

    @Override
    public long diskReadBytes() {
        return diskReadBytes;
    }

    @Override
    public long diskWriteBytes() {
        return diskWriteBytes;
    }

    @Override
    public int priority() {
        return priority;
    }

    @Override
    public int niceValue() {
        return niceValue;
    }

    @Override
    public int threadCount() {
        return threadCount;
    }

    @Override
    public String executablePath() {
        return executablePath;
    }

    @Override
    public String workingDirectory() {
        return workingDirectory;
    }
}
