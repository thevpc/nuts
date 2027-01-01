package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.io.NPsInfo;
import net.thevpc.nuts.io.NpsStatus;
import net.thevpc.nuts.io.NpsType;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NStringUtils;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

public class DefaultNPsInfoBuilder implements NBlankable {
    private String id;
    private String parentPid;
    private long networkReceivedBytes = -1;
    private long networkSentBytes = -1;
    private long gpuMemoryBytes = -1;
    private String name;
    private String user;
    private String title;
    private String cmdLine;
    private double percentCpu;
    private double percentMem;
    private long virtualMemorySize;
    private long residentSetSize;
    private String terminal;
    private String[] cmdLineArgs;
    private Instant startTime;
    private long time;
    private NpsStatus status;
    private NpsType type;
    private Set<String> statusFlags;
    private String cgroupPath = "";
    private String systemdUnit = "";
    private String containerRuntime = "";
    private String containerId = "";
    private boolean localProcess = true;
    private net.thevpc.nuts.io.NJavaProcessInfo javaProcess;
    private boolean javaProcessResolved;
    private long diskReadBytes = -1;
    private long diskWriteBytes = -1;
    private int priority = -1;
    private int niceValue = -1;
    private int threadCount = -1;
    private String executablePath = "";
    private String workingDirectory = "";


    @Override
    public boolean isBlank() {
        if(!NBlankable.isBlank(id)){
            return false;
        }
        if(!NBlankable.isBlank(parentPid)){
            return false;
        }
        if(networkReceivedBytes >= 0 || networkSentBytes >= 0 || gpuMemoryBytes >= 0){
            return false;
        }
        if(!NBlankable.isBlank(name)){
            return false;
        }
        if(!NBlankable.isBlank(user)){
            return false;
        }
        if(!NBlankable.isBlank(title)){
            return false;
        }
        if(!NBlankable.isBlank(cmdLine)){
            return false;
        }
        if(percentCpu!=0){
            return false;
        }
        if(percentMem!=0){
            return false;
        }
        if(residentSetSize!=0){
            return false;
        }
        if(virtualMemorySize!=0){
            return false;
        }
        if(time!=0){
            return false;
        }
        if(!NBlankable.isBlank(terminal)){
            return false;
        }
        if(cmdLineArgs!=null){
            return false;
        }
        if(startTime!=null){
            return false;
        }
        if(status!=null){
            return false;
        }
        if(type!=null){
            return false;
        }
        if(statusFlags!=null){
            return false;
        }
        return true;
    }

    public String getCgroupPath() {
        return cgroupPath;
    }

    public DefaultNPsInfoBuilder setCgroupPath(String cgroupPath) {
        this.cgroupPath = cgroupPath == null ? "" : cgroupPath;
        return this;
    }

    public String getSystemdUnit() {
        return systemdUnit;
    }

    public DefaultNPsInfoBuilder setSystemdUnit(String systemdUnit) {
        this.systemdUnit = systemdUnit == null ? "" : systemdUnit;
        return this;
    }

    public String getContainerRuntime() {
        return containerRuntime;
    }

    public DefaultNPsInfoBuilder setContainerRuntime(String containerRuntime) {
        this.containerRuntime = containerRuntime == null ? "" : containerRuntime;
        return this;
    }

    public String getContainerId() {
        return containerId;
    }

    public DefaultNPsInfoBuilder setContainerId(String containerId) {
        this.containerId = containerId == null ? "" : containerId;
        return this;
    }

    public boolean isLocalProcess() {
        return localProcess;
    }

    public DefaultNPsInfoBuilder setLocalProcess(boolean localProcess) {
        this.localProcess = localProcess;
        return this;
    }

    public net.thevpc.nuts.io.NJavaProcessInfo getJavaProcess() {
        if (!javaProcessResolved) {
            javaProcessResolved = true;
            try {
                long pid = -1;
                if (!NBlankable.isBlank(id)) {
                    try {
                        pid = Long.parseLong(id.trim());
                    } catch (Exception ignored) {
                    }
                }
                javaProcess = NPsiJavaProcessInspector.inspect(pid, name, cmdLine, cmdLineArgs, localProcess);
            } catch (Throwable ignored) {
                javaProcess = null;
            }
        }
        return javaProcess;
    }

    public DefaultNPsInfoBuilder setJavaProcess(net.thevpc.nuts.io.NJavaProcessInfo javaProcess) {
        this.javaProcess = javaProcess;
        this.javaProcessResolved = true;
        return this;
    }

    public long getDiskReadBytes() {
        return diskReadBytes;
    }

    public DefaultNPsInfoBuilder setDiskReadBytes(long diskReadBytes) {
        this.diskReadBytes = diskReadBytes;
        return this;
    }

    public long getDiskWriteBytes() {
        return diskWriteBytes;
    }

    public DefaultNPsInfoBuilder setDiskWriteBytes(long diskWriteBytes) {
        this.diskWriteBytes = diskWriteBytes;
        return this;
    }

    public int getPriority() {
        return priority;
    }

    public DefaultNPsInfoBuilder setPriority(int priority) {
        this.priority = priority;
        return this;
    }

    public int getNiceValue() {
        return niceValue;
    }

    public DefaultNPsInfoBuilder setNiceValue(int niceValue) {
        this.niceValue = niceValue;
        return this;
    }

    public int getThreadCount() {
        return threadCount;
    }

    public DefaultNPsInfoBuilder setThreadCount(int threadCount) {
        this.threadCount = threadCount;
        return this;
    }

    public String getExecutablePath() {
        return executablePath;
    }

    public DefaultNPsInfoBuilder setExecutablePath(String executablePath) {
        this.executablePath = executablePath == null ? "" : executablePath;
        return this;
    }

    public String getWorkingDirectory() {
        return workingDirectory;
    }

    public DefaultNPsInfoBuilder setWorkingDirectory(String workingDirectory) {
        this.workingDirectory = workingDirectory == null ? "" : workingDirectory;
        return this;
    }

    public String getPid() {
        return id;
    }

    public String getParentPid() {
        return parentPid;
    }

    public DefaultNPsInfoBuilder setParentPid(String parentPid) {
        this.parentPid = parentPid;
        return this;
    }

    public long getNetworkReceivedBytes() {
        return networkReceivedBytes;
    }

    public DefaultNPsInfoBuilder setNetworkReceivedBytes(long networkReceivedBytes) {
        this.networkReceivedBytes = networkReceivedBytes;
        return this;
    }

    public long getNetworkSentBytes() {
        return networkSentBytes;
    }

    public DefaultNPsInfoBuilder setNetworkSentBytes(long networkSentBytes) {
        this.networkSentBytes = networkSentBytes;
        return this;
    }

    public long getGpuMemoryBytes() {
        return gpuMemoryBytes;
    }

    public DefaultNPsInfoBuilder setGpuMemoryBytes(long gpuMemoryBytes) {
        this.gpuMemoryBytes = gpuMemoryBytes;
        return this;
    }

    public NpsType getType() {
        return type;
    }

    public DefaultNPsInfoBuilder setType(NpsType type) {
        this.type = type;
        return this;
    }

    public String getName() {
        return name;
    }

    public String getTitle() {
        return title;
    }

    public String getCmdLine() {
        return cmdLine;
    }

    public String[] getCmdLineArgs() {
        return cmdLineArgs;
    }

    public String getId() {
        return id;
    }

    public NpsStatus getStatus() {
        return status;
    }

    public DefaultNPsInfoBuilder setStatus(NpsStatus status) {
        this.status = status;
        return this;
    }

    public Set<String> getStatusFlags() {
        return statusFlags;
    }

    public DefaultNPsInfoBuilder setStatusFlags(Set<String> statusFlags) {
        this.statusFlags = statusFlags;
        return this;
    }

    public DefaultNPsInfoBuilder setId(String id) {
        this.id = id;
        return this;
    }

    public DefaultNPsInfoBuilder setName(String name) {
        this.name = name;
        return this;
    }

    public String getUser() {
        return user;
    }

    public DefaultNPsInfoBuilder setUser(String user) {
        this.user = user;
        return this;
    }

    public DefaultNPsInfoBuilder setTitle(String title) {
        this.title = title;
        return this;
    }

    public DefaultNPsInfoBuilder setCmdLine(String cmdLine) {
        this.cmdLine = cmdLine;
        return this;
    }

    public double getPercentCpu() {
        return percentCpu;
    }

    public DefaultNPsInfoBuilder setPercentCpu(double percentCpu) {
        this.percentCpu = percentCpu;
        return this;
    }

    public double getPercentMem() {
        return percentMem;
    }

    public DefaultNPsInfoBuilder setPercentMem(double percentMem) {
        this.percentMem = percentMem;
        return this;
    }

    public long getVirtualMemorySize() {
        return virtualMemorySize;
    }

    public DefaultNPsInfoBuilder setVirtualMemorySize(long virtualMemorySize) {
        this.virtualMemorySize = virtualMemorySize;
        return this;
    }

    public long getResidentSetSize() {
        return residentSetSize;
    }

    public DefaultNPsInfoBuilder setResidentSetSize(long residentSetSize) {
        this.residentSetSize = residentSetSize;
        return this;
    }

    public String getTerminal() {
        return terminal;
    }

    public DefaultNPsInfoBuilder setTerminal(String terminal) {
        this.terminal = terminal;
        return this;
    }

    public DefaultNPsInfoBuilder setCmdLineArgs(String[] cmdLineArgs) {
        this.cmdLineArgs = cmdLineArgs;
        return this;
    }

    public Instant getStartTime() {
        return startTime;
    }

    public DefaultNPsInfoBuilder setStartTime(Instant startTime) {
        this.startTime = startTime;
        return this;
    }

    public long getTime() {
        return time;
    }

    public DefaultNPsInfoBuilder setTime(long time) {
        this.time = time;
        return this;
    }

    public NPsInfo build() {
        return new DefaultNPsInfo(id, parentPid, NStringUtils.stripToNull(name), user, title, cmdLine, cmdLineArgs,
                status == null ? NpsStatus.UNKNOWN : status,
                type == null ? NpsType.UNKNOWN : type,
                statusFlags == null ? Collections.emptySet() : Collections.unmodifiableSet(new TreeSet<>(statusFlags.stream().filter(Objects::nonNull).map(NStringUtils::strip).collect(Collectors.toSet()))),
                percentCpu, percentMem, virtualMemorySize, residentSetSize, terminal, startTime, time,
                networkReceivedBytes, networkSentBytes, gpuMemoryBytes, cgroupPath, systemdUnit,
                containerRuntime, containerId, getJavaProcess(),
                diskReadBytes, diskWriteBytes, priority, niceValue, threadCount, executablePath, workingDirectory);
    }

    @Override
    public String toString() {
        return "DefaultNPsInfoBuilder{" +
                "id='" + id + '\'' +
                ", name='" + name + '\'' +
                ", user='" + user + '\'' +
                ", title='" + title + '\'' +
                ", cmdLine='" + cmdLine + '\'' +
                ", percentCpu=" + percentCpu +
                ", percentMem=" + percentMem +
                ", virtualMemorySize=" + virtualMemorySize +
                ", residentSetSize=" + residentSetSize +
                ", terminal='" + terminal + '\'' +
                ", cmdLineArgs=" + Arrays.toString(cmdLineArgs) +
                ", startTime=" + startTime +
                ", time=" + time +
                ", status=" + status +
                ", flags=" + statusFlags +
                '}';
    }
}
