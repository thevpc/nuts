package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.artifact.NVersionFilter;
import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.command.NExecutionException;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NDescribables;
import net.thevpc.nuts.io.NExecInput;
import net.thevpc.nuts.net.NConnectionString;
import net.thevpc.nuts.pipeline.NIterator;
import net.thevpc.nuts.pipeline.NIteratorBuilder;
import net.thevpc.nuts.pipeline.NStream;
import net.thevpc.nuts.platform.*;
import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.runtime.standalone.util.stream.NStreamBase;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.io.NProcessDetails;
import net.thevpc.nuts.io.NProcessSocket;
import net.thevpc.nuts.io.NPsInfo;
import net.thevpc.nuts.io.NPs;

import java.io.File;
import java.io.StringReader;
import java.util.*;

import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.io.NPath;

import net.thevpc.nuts.util.*;

@NScore(fixed = NScorable.DEFAULT_SCORE)
public class DefaultNPs implements NPs {

    private NRuntimeDistributionFamily platformFamily;
    private NConnectionString connectionString;
    private boolean failFast;
    private boolean includeNetwork;
    private boolean includeGpuMemory;
    private boolean includeDiskIo;

    public DefaultNPs() {
    }

    @Override
    public boolean isFailFast() {
        return failFast;
    }

    @Override
    public NPs includeNetwork(boolean includeNetwork) {
        this.includeNetwork = includeNetwork;
        return this;
    }

    @Override
    public boolean isIncludeNetwork() {
        return includeNetwork;
    }

    @Override
    public NPs includeGpuMemory(boolean includeGpuMemory) {
        this.includeGpuMemory = includeGpuMemory;
        return this;
    }

    @Override
    public boolean isIncludeGpuMemory() {
        return includeGpuMemory;
    }

    @Override
    public NPs includeDiskIo(boolean includeDiskIo) {
        this.includeDiskIo = includeDiskIo;
        return this;
    }

    @Override
    public boolean isIncludeDiskIo() {
        return includeDiskIo;
    }

    @Override
    public NConnectionString connectionString() {
        return connectionString;
    }

    @Override
    public NPs connectionString(String host) {
        this.connectionString = host == null ? null : NConnectionString.of(host);
        return this;
    }

    @Override
    public NPs at(String host) {
        return this.connectionString(host);
    }

    @Override
    public NPs connectionString(NConnectionString host) {
        this.connectionString = host;
        return this;
    }

    @Override
    public NPs at(NConnectionString host) {
        return connectionString(host);
    }



    @Override
    public boolean isSupportedKillProcess() {
        NEnv target = NEnv.of(connectionString);
        NOsFamily f = target.osFamily();

        return f == NOsFamily.LINUX || f == NOsFamily.MACOS || f == NOsFamily.UNIX || f == NOsFamily.WINDOWS;
    }

    /**
     * Only strictly positive numeric pids are accepted. Values such as "-1" or "0"
     * would make kill(1) signal every process of the user / the whole process group.
     */
    private static boolean isValidPid(String processId) {
        if (processId == null || processId.isEmpty() || processId.length() > 10) {
            return false;
        }
        for (int i = 0; i < processId.length(); i++) {
            char c = processId.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return Long.parseLong(processId) > 0;
    }

    @Override
    public boolean killProcess(String processId) {
        if (!isValidPid(processId)) {
            if (isFailFast()) {
                throw new NUnsupportedOperationException(NMsg.ofC("invalid process id : %s", processId));
            }
            return false;
        }
        NEnv target = NEnv.of(connectionString);
        NOsFamily f = target.osFamily();
        switch (f) {
            case LINUX:
            case MACOS:
            case UNIX: {
                return NExec.ofSystem("kill", "-9", processId)
                        .at(connectionString)
                        .failFast(isFailFast())
                        .grabOut().grabErr()
                        .exitCode() == 0;
            }
            case WINDOWS: {
                if(NBlankable.isBlank(connectionString)) {
                    String taskkill = NWorkspace.of().findSysCommand("taskkill").orNull();
                    if (taskkill != null) {
                        return NExec.ofSystem(taskkill, "/PID", processId, "/F")
                                .at(connectionString)
                                .failFast(isFailFast())
                                .grabOut().grabErr()
                                .exitCode() == 0;
                    }
                    throw new NUnsupportedOperationException(NMsg.ofC("unsupported kill process in : %s", NEnv.of().osFamily().id()));
                }else{
                    return NExec.ofSystem("taskkill", "/PID", processId, "/F")
                            .at(connectionString)
                            .failFast(isFailFast())
                            .grabOut().grabErr()
                            .exitCode() == 0;
                }
            }
        }
        if (isFailFast()) {
            throw new NUnsupportedOperationException(NMsg.ofC("unsupported kill process in : %s", NEnv.of().osFamily().id()));
        } else {
            return false;
        }
    }

    private boolean posixSignal(String processId, String signal) {
        if (!isValidPid(processId)) {
            return false;
        }
        NEnv target = NEnv.of(connectionString);
        NOsFamily f = target.osFamily();
        switch (f) {
            case LINUX:
            case MACOS:
            case UNIX:
                return NExec.ofSystem("kill", signal, processId)
                        .at(connectionString)
                        .failFast(false)
                        .grabOut().grabErr()
                        .exitCode() == 0;
            default:
                return false;
        }
    }

    @Override
    public boolean terminateProcess(String processId) {
        if (!isValidPid(processId)) {
            return false;
        }
        NEnv target = NEnv.of(connectionString);
        NOsFamily f = target.osFamily();
        if (f == NOsFamily.WINDOWS) {
            return NExec.ofSystem("taskkill", "/PID", processId)
                    .at(connectionString)
                    .failFast(false)
                    .grabOut().grabErr()
                    .exitCode() == 0;
        }
        return posixSignal(processId, "-TERM");
    }

    @Override
    public boolean suspendProcess(String processId) {
        return posixSignal(processId, "-STOP");
    }

    @Override
    public boolean resumeProcess(String processId) {
        return posixSignal(processId, "-CONT");
    }

    @Override
    public boolean setProcessPriority(String processId, int niceValue) {
        if (!isValidPid(processId)) {
            return false;
        }
        NEnv target = NEnv.of(connectionString);
        NOsFamily f = target.osFamily();
        if (f == NOsFamily.LINUX || f == NOsFamily.MACOS || f == NOsFamily.UNIX) {
            return NExec.ofSystem("renice", "-n", Integer.toString(niceValue), "-p", processId)
                    .at(connectionString)
                    .failFast(false)
                    .grabOut().grabErr()
                    .exitCode() == 0;
        }
        return false;
    }

    @Override
    public List<NProcessSocket> networkSockets() {
        if (!NBlankable.isBlank(connectionString)) {
            return Collections.emptyList();
        }
        try {
            if (NEnv.of().osFamily() == NOsFamily.LINUX) {
                return new LinuxNetworkSocketsCollector().collect();
            }
        } catch (Throwable ignored) {
        }
        return Collections.emptyList();
    }

    @Override
    public NProcessDetails processDetails(String processId) {
        if (!isValidPid(processId) || !NBlankable.isBlank(connectionString)) {
            return NProcessDetails.empty(processId);
        }
        try {
            if (NEnv.of().osFamily() == NOsFamily.LINUX) {
                return new LinuxProcessDetailsCollector().collect(processId);
            }
        } catch (Throwable ignored) {
        }
        return NProcessDetails.empty(processId);
    }

    @Override
    public NPs failFast(boolean failFast) {
        this.failFast=failFast;
        return this;
    }


    @Override
    public NRuntimeDistributionFamily platformFamily() {
        return platformFamily;
    }

    public NPs platformFamily(NRuntimeDistributionFamily platformFamily) {
        this.platformFamily = platformFamily;
        return this;
    }

    private static String getJpsJavaHome2(String version) {
        List<String> detectedJavaHomes = new ArrayList<>();
        String jh = System.getProperty("java.home");
        detectedJavaHomes.add(jh);
        String v = getJpsJavaHome(jh);
        if (v != null) {
            return v;
        }
        NWorkspace workspace = NWorkspace.of();
        NVersionFilter nvf = NBlankable.isBlank(version) ? null : NVersion.get(version).get().toFilter();
        NRuntimeDistribution[] availableJava = NRuntimeDistributionManager.of().findRuntimeDistributions(NRuntimeDistributionFamily.JAVA,
                java -> NRuntimeDistribution.JAVA_PRODUCT_JDK.equals(java.product()) && (nvf == null || nvf.acceptVersion(NVersion.get(java.version()).get()))
        ).toArray(NRuntimeDistribution[]::new);
        for (NRuntimeDistribution java : availableJava) {
            detectedJavaHomes.add(java.path());
            v = getJpsJavaHome(java.path());
            if (v != null) {
                return v;
            }
        }
        throw new NExecutionException(
                NMsg.ofC("unable to resolve a valid jdk installation. "
                                + "Either run nuts with a valid JDK/SDK (not JRE) or register a valid one using 'nuts settings' command. "
                                + "All the followings are invalid : \n%s",
                        String.join("\n", detectedJavaHomes)
                ),
                NExecutionException.ERROR_2);
    }

    private static String getJpsJavaHome(String base) {
        File jh = new File(base);
        if (new File(jh, ".." + File.separator + "bin" + File.separator + "jps").exists()) {
            return jh.getParent();
        }
        if (new File(jh, "bin" + File.separator + "jps").exists()) {
            return jh.getPath();
        }
        return null;
    }

    @Override
    public NStream<NPsInfo> getResultList() {
        NEnv target = NEnv.of(connectionString);
        NOsFamily cmdOsFamily = target.osFamily();
        NRuntimeDistributionFamily processType = NUtils.firstNonNull(platformFamily, NRuntimeDistributionFamily.OS);
        switch (processType) {
            case JAVA:
                return getResultListJava(target, cmdOsFamily);
            case OS:
                return getResultListOS(target, cmdOsFamily);
        }
        if (isFailFast()) {
            throw new NIllegalArgumentException(NMsg.ofC("unsupported list processes of type : %s", processType));
        }
        return NStreamBase.ofEmpty("process-" + processType.id());
    }

    private NStream<NPsInfo> getResultListOS(NEnv target, NOsFamily cmdOsFamily) {
        switch (cmdOsFamily) {
            case LINUX: {
                if (NBlankable.isBlank(connectionString)) {
                    try {
                        List<NPsInfo> local = new LinuxProcPsCollector().collect(isIncludeNetwork(), isIncludeGpuMemory(), isIncludeDiskIo());
                        if (!local.isEmpty()) {
                            return NStream.ofIterable(local);
                        }
                    } catch (Throwable ignored) {
                        // fall back to ps below
                    }
                }
                NExec u = NExec.of()
                        .system()
                        .in(NExecInput.ofNull())
                        .at(connectionString)
                        .command("ps", "-eo", "user,pid,%cpu,%mem,vsz,rss,tty,stat,lstart,time,command")
                        .grabErr()
                        .failFast(isFailFast())
                        .grabOut();
                String grabbedOutString = u.grabbedOut();
                return new LinuxPsParser(NBlankable.isBlank(connectionString))
                        .parse(new StringReader(grabbedOutString));
            }
            case UNIX:
            case MACOS: {
                NExec u = NExec.of()
                        .system()
                        .in(NExecInput.ofNull())
                        .at(connectionString)
                        .command("ps", "-axo", "user,pid,ppid,%cpu,%mem,vsz,rss,tty,stat,lstart,time,command")
                        .grabErr()
                        .failFast(isFailFast())
                        .grabOut();
                return new PosixPsParser(true, true, NBlankable.isBlank(connectionString))
                        .parse(new StringReader(u.grabbedOut()));
            }
            case WINDOWS: {
                final int IMPL_WmiObject_Win32_Process_Csv = 1;
                final int IMPL_WmiObject_Win32_Process_NoFile = 2;
                int mode = IMPL_WmiObject_Win32_Process_NoFile;
                switch (mode) {
                    case IMPL_WmiObject_Win32_Process_Csv: {
                        return new WindowsPsCsvCaller(connectionString).call(isFailFast());
                    }
                    case IMPL_WmiObject_Win32_Process_NoFile: {
                        return new WindowsPs1Caller(connectionString).call(isFailFast());
                    }
                }
            }
        }
        if (isFailFast()) {
            throw new NIllegalArgumentException(NMsg.ofC("unsupported list processes of type : OS"));
        }
        return NStreamBase.ofEmpty("process");
    }


    private NStream<NPsInfo> getResultListJava(NEnv target, NOsFamily cmdOsFamily) {
        boolean remote = !NBlankable.isBlank(connectionString);
        String separator;
        if (remote) {
            switch (cmdOsFamily) {
                case WINDOWS: {
                    separator = "\\";
                    break;
                }
                default: {
                    separator = "/";
                }
            }
        } else {
            separator = File.separator;
        }
        NIterator<NPsInfo> it = NIteratorBuilder.ofSupplier(() -> {
            String cmd = "jps";
            NExec b = null;
            boolean mainArgs = true;
            boolean vmArgs = true;
            String jdkHome = null;
            if (!remote) {
                jdkHome = getJpsJavaHome2("");
            }
            if (jdkHome != null) {
                cmd = jdkHome + separator + "bin" + separator + cmd;
            }
            b = NExec.of()
                    .system()
                    .at(connectionString)
                    .command(cmd)
                    .command("-l" + (mainArgs ? "m" : "") + (vmArgs ? "v" : ""))
                    .grabAll()
                    .failFast(isFailFast());
            b.exitCode();
            if (b.exitCode() == 0) {
                String out = b.grabbedOut();
                String[] split = out.split("\n");
                return Arrays.asList(split).iterator();
            }
            return NIterator.ofEmpty();
        }, () -> NElement.ofString("jps")).map(
                NFunction.of(
                        (String line) -> {
                            DefaultNPsInfoBuilder p = new DefaultNPsInfoBuilder();
                            int s1 = line.indexOf(' ');
                            int s2 = line.indexOf(' ', s1 + 1);
                            String pid = line.substring(0, s1).trim();
                            String cls = line.substring(s1 + 1, s2 < 0 ? line.length() : s2).trim();
                            String cmdLineString = s2 >= 0 ? line.substring(s2 + 1).trim() : "";
                            String[] parsedCmdLine = null;
                            parsedCmdLine = betterArgs(pid, target);
                            if (parsedCmdLine == null) {
                                parsedCmdLine = NCmdLine.of(cmdLineString, null).toStringArray();
                            }
                            p.setId(pid)
                                    .setLocalProcess(!remote)
                                    .setName(cls)
                                    .setCmdLine(cmdLineString)
                                    .setCmdLineArgs(parsedCmdLine);
                            return p.build();
                        }).withDescription(NDescribables.ofDesc("processInfo"))).build();
        return NStreamBase.ofIterator("process-" + platformFamily(), it);
    }

    private String[] betterArgs(String pid, NEnv target) {
        switch (target.osFamily()) {
            case LINUX:
            case UNIX:
            case MACOS: {
                try {
                    NPath procFile =
                            NBlankable.isBlank(connectionString) ?
                                    NPath.of("/proc/" + pid + "/cmdline") :
                                    NPath.of(connectionString.withPath("/proc/" + pid + "/cmdline"));
                    if (procFile.exists()) {
                        return procFile.readString().split("\0");
                    }
                } catch (Exception ex) {

                }
                break;
            }
        }
        return null;
    }
}
