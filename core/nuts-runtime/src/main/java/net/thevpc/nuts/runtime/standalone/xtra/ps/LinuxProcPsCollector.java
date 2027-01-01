package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.io.NPsInfo;
import net.thevpc.nuts.io.NpsStatus;
import net.thevpc.nuts.io.NpsType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Native Linux process collector reading {@code /proc/<pid>} directly. It
 * avoids spawning {@code ps} per snapshot, exposes the parent pid required for
 * process trees, keeps full command lines, and can merge best-effort per-pid
 * socket byte counters ({@link LinuxProcessNetworkProbe}) and GPU memory
 * ({@link NvidiaProcessGpuMemoryProbe}).
 * <p>
 * Static process facts (user, command line, name, type) are cached by pid +
 * start ticks so steady-state snapshots only read {@code /proc/<pid>/stat} for
 * known processes; this roughly cuts process sampling I/O by two thirds and
 * keeps the monitor's CPU footprint low.
 * </p>
 */
public class LinuxProcPsCollector {
    private static final double USER_HZ = 100.0;
    private static final int PAGE_KB = 4;

    private static final ConcurrentMap<String, CachedProc> PROC_CACHE = new ConcurrentHashMap<String, CachedProc>();
    private static volatile Map<String, String> USERS_CACHE;
    private static volatile long BOOT_TIME_SECONDS = -1;
    private static volatile long TOTAL_MEMORY_KB = -1;

    private final Path procRoot;
    private final boolean canonicalRoot;

    public LinuxProcPsCollector() {
        this(Paths.get("/proc"));
    }

    public LinuxProcPsCollector(Path procRoot) {
        this.procRoot = procRoot == null ? Paths.get("/proc") : procRoot;
        String norm;
        try {
            norm = this.procRoot.toAbsolutePath().normalize().toString();
        } catch (Throwable t) {
            norm = this.procRoot.toString();
        }
        this.canonicalRoot = "/proc".equals(norm);
    }

    public List<NPsInfo> collect(boolean includeNetwork) {
        return collect(includeNetwork, false);
    }

    public List<NPsInfo> collect(boolean includeNetwork, boolean includeGpuMemory) {
        return collect(includeNetwork, includeGpuMemory, false);
    }

    public List<NPsInfo> collect(boolean includeNetwork, boolean includeGpuMemory, boolean includeDiskIo) {
        Map<String, long[]> network = includeNetwork ? LinuxProcessNetworkProbe.sample() : null;
        Map<String, Long> gpuMemory = includeGpuMemory ? NvidiaProcessGpuMemoryProbe.sample() : null;
        Map<String, String> users = canonicalRoot ? users() : readUsersNow();
        long bootTimeSeconds = canonicalRoot ? bootTimeSeconds() : readBootTimeSecondsNow();
        long totalMemoryKb = canonicalRoot ? totalMemoryKb() : readTotalMemoryKbNow();
        long nowMillis = System.currentTimeMillis();
        List<NPsInfo> result = new ArrayList<NPsInfo>();
        if (!Files.isDirectory(procRoot)) {
            return result;
        }
        Set<String> seen = new HashSet<String>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(procRoot)) {
            for (Path dir : stream) {
                String pid = dir.getFileName().toString();
                if (!isDigits(pid)) {
                    continue;
                }
                try {
                    NPsInfo info = readProcess(dir, pid, users, bootTimeSeconds, totalMemoryKb, nowMillis,
                            network, gpuMemory, includeDiskIo, seen);
                    if (info != null) {
                        result.add(info);
                    }
                } catch (Throwable ignored) {
                    // process exited or entry became unreadable mid-scan
                }
            }
        } catch (Throwable ignored) {
        }
        if (canonicalRoot && PROC_CACHE.size() > seen.size() + 64) {
            for (String key : PROC_CACHE.keySet()) {
                if (!seen.contains(key)) {
                    PROC_CACHE.remove(key);
                }
            }
        }
        Collections.sort(result, new Comparator<NPsInfo>() {
            @Override
            public int compare(NPsInfo a, NPsInfo b) {
                long pa = parseLong(a.pid(), Long.MAX_VALUE);
                long pb = parseLong(b.pid(), Long.MAX_VALUE);
                return pa < pb ? -1 : (pa > pb ? 1 : 0);
            }
        });
        return result;
    }

    private NPsInfo readProcess(Path dir, String pid, Map<String, String> users, long bootTimeSeconds,
                                long totalMemoryKb, long nowMillis, Map<String, long[]> network,
                                Map<String, Long> gpuMemory, boolean includeDiskIo, Set<String> seen) {
        String stat = readText(dir.resolve("stat"));
        if (stat == null) {
            return null;
        }
        int l = stat.indexOf('(');
        int r = stat.lastIndexOf(')');
        if (l < 0 || r <= l) {
            return null;
        }
        String comm = stat.substring(l + 1, r);
        String[] tail = stat.substring(r + 1).trim().split("\\s+");
        if (tail.length < 22) {
            return null;
        }
        long startTicks = parseLong(tail[19], 0);
        CachedProc cached = null;
        if (canonicalRoot) {
            cached = PROC_CACHE.get(pid);
            if (cached != null && cached.startTicks != startTicks) {
                cached = null;
            }
        }
        if (cached == null) {
            cached = readStatic(dir, pid, startTicks, comm, users);
            if (cached == null) {
                return null;
            }
            if (canonicalRoot) {
                PROC_CACHE.put(pid, cached);
            }
        }
        if (canonicalRoot) {
            seen.add(pid);
        }

        char stateChar = tail[0].isEmpty() ? '?' : tail[0].charAt(0);
        String parentPid = tail[1];
        long utime = parseLong(tail[11], 0);
        long stime = parseLong(tail[12], 0);
        long threads = parseLong(tail[17], 0);
        int priority = (int) parseLong(tail[15], -1);
        int niceValue = (int) parseLong(tail[16], -1);
        long vsizeBytes = parseLong(tail[20], 0);
        long rssPages = parseLong(tail[21], 0);
        long rssKb = rssPages * PAGE_KB;
        long vsizeKb = vsizeBytes / 1024;

        double cpuSeconds = (utime + stime) / USER_HZ;
        long cpuTimeMillis = Math.round(cpuSeconds * 1000.0);
        Instant startTime = null;
        double lifetimePercent = 0;
        if (bootTimeSeconds > 0) {
            long startMillis = bootTimeSeconds * 1000L + Math.round(startTicks * (1000.0 / USER_HZ));
            startTime = Instant.ofEpochMilli(startMillis);
            double lifetimeSeconds = Math.max(0.001, (nowMillis - startMillis) / 1000.0);
            lifetimePercent = cpuSeconds * 100.0 / lifetimeSeconds;
        }
        double memPercent = totalMemoryKb > 0 ? (rssKb * 100.0 / totalMemoryKb) : 0.0;

        Set<String> flags = new HashSet<String>();
        NpsStatus npsStatus = PosixPsParser.parseStat(String.valueOf(stateChar), flags);
        if (threads > 1) {
            flags.add("multi-threaded");
        }

        long netReceived = -1;
        long netSent = -1;
        if (network != null) {
            long[] v = network.get(pid);
            netReceived = v == null ? 0 : v[0];
            netSent = v == null ? 0 : v[1];
        }
        long gpuMemoryBytes = -1;
        if (gpuMemory != null) {
            Long gm = gpuMemory.get(pid);
            gpuMemoryBytes = gm == null ? 0 : gm;
        }

        DefaultNPsInfoBuilder b = new DefaultNPsInfoBuilder();
        b.setId(pid);
        b.setParentPid(parentPid);
        b.setName(cached.name);
        b.setUser(cached.user);
        b.setTitle(cached.comm);
        b.setCmdLine(cached.cmdLine);
        b.setCmdLineArgs(cached.cmdArgs);
        b.setStatus(npsStatus);
        b.setStatusFlags(flags);
        b.setPercentCpu(lifetimePercent);
        b.setPercentMem(memPercent);
        b.setVirtualMemorySize(vsizeKb);
        b.setResidentSetSize(rssKb);
        b.setTerminal(null);
        b.setStartTime(startTime);
        b.setTime(cpuTimeMillis);
        b.setType(cached.type);
        b.setNetworkReceivedBytes(netReceived);
        b.setNetworkSentBytes(netSent);
        b.setGpuMemoryBytes(gpuMemoryBytes);
        b.setCgroupPath(cached.cgroup.cgroupPath());
        b.setSystemdUnit(cached.cgroup.systemdUnit());
        b.setContainerRuntime(cached.cgroup.containerRuntime());
        b.setContainerId(cached.cgroup.containerId());
        b.setPriority(priority);
        b.setNiceValue(niceValue);
        b.setThreadCount((int) Math.min(Integer.MAX_VALUE, Math.max(0, threads)));
        b.setExecutablePath(cached.executablePath);
        b.setWorkingDirectory(cached.workingDirectory);
        if (includeDiskIo) {
            long[] dio = readDiskIo(dir);
            b.setDiskReadBytes(dio[0]);
            b.setDiskWriteBytes(dio[1]);
        }
        return b.build();
    }

    /** Reads data that cannot change while the pid + start ticks are the same. */
    private CachedProc readStatic(Path dir, String pid, long startTicks, String comm, Map<String, String> users) {
        long uid = -1;
        String status = readText(dir.resolve("status"));
        if (status != null) {
            for (String line : status.split("\\R")) {
                if (line.startsWith("Uid:")) {
                    String[] p = line.substring(4).trim().split("\\s+");
                    if (p.length > 0) {
                        uid = parseLong(p[0], -1);
                    }
                    break;
                }
            }
        }
        byte[] cmdBytes = readBytes(dir.resolve("cmdline"));
        List<String> args = new ArrayList<String>();
        if (cmdBytes != null && cmdBytes.length > 0) {
            StringBuilder cur = new StringBuilder();
            for (byte b : cmdBytes) {
                if (b == 0) {
                    if (cur.length() > 0) {
                        args.add(cur.toString());
                        cur.setLength(0);
                    }
                } else {
                    cur.append((char) (b & 0xff));
                }
            }
            if (cur.length() > 0) {
                args.add(cur.toString());
            }
        }
        NpsType type;
        String name;
        String cmdLine;
        String[] cmdArgs;
        if (args.isEmpty()) {
            type = NpsType.KERNEL_THREAD;
            name = comm;
            cmdLine = comm;
            cmdArgs = null;
        } else {
            type = NpsType.PROCESS;
            cmdArgs = args.toArray(new String[0]);
            StringBuilder cl = new StringBuilder();
            for (int i = 0; i < cmdArgs.length; i++) {
                if (i > 0) {
                    cl.append(' ');
                }
                cl.append(cmdArgs[i]);
            }
            cmdLine = cl.toString();
            name = baseName(cmdArgs[0]);
            if (name.isEmpty()) {
                name = comm;
            }
        }
        String user = uid >= 0 ? users.get(String.valueOf(uid)) : null;
        if (user == null || user.isEmpty()) {
            user = uid >= 0 ? String.valueOf(uid) : "?";
        }
        ProcessCgroup cg = ProcessCgroup.empty();
        try {
            Path cgFile = dir.resolve("cgroup");
            if (Files.isRegularFile(cgFile)) {
                cg = ProcessCgroup.parse(new String(Files.readAllBytes(cgFile), StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
        String exe = readLink(dir.resolve("exe"));
        String cwd = readLink(dir.resolve("cwd"));
        return new CachedProc(startTicks, user, comm, name, cmdLine, cmdArgs, type, cg, exe, cwd);
    }

    private static final class CachedProc {
        final long startTicks;
        final String user;
        final String comm;
        final String name;
        final String cmdLine;
        final String[] cmdArgs;
        final NpsType type;
        final ProcessCgroup cgroup;
        final String executablePath;
        final String workingDirectory;

        CachedProc(long startTicks, String user, String comm, String name, String cmdLine, String[] cmdArgs,
                   NpsType type, ProcessCgroup cgroup, String executablePath, String workingDirectory) {
            this.startTicks = startTicks;
            this.user = user;
            this.comm = comm;
            this.name = name;
            this.cmdLine = cmdLine;
            this.cmdArgs = cmdArgs;
            this.type = type;
            this.cgroup = cgroup;
            this.executablePath = executablePath;
            this.workingDirectory = workingDirectory;
        }
    }

    private static String readLink(Path link) {
        try {
            return Files.readSymbolicLink(link).toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static long[] readDiskIo(Path dir) {
        long read = -1;
        long write = -1;
        String io = readText(dir.resolve("io"));
        if (io != null) {
            for (String line : io.split("\\R")) {
                if (line.startsWith("read_bytes:")) {
                    read = parseLong(line.substring("read_bytes:".length()).trim(), -1);
                } else if (line.startsWith("write_bytes:")) {
                    write = parseLong(line.substring("write_bytes:".length()).trim(), -1);
                }
            }
        }
        return new long[]{read, write};
    }

    private Map<String, String> users() {
        Map<String, String> u = USERS_CACHE;
        if (u == null) {
            synchronized (LinuxProcPsCollector.class) {
                u = USERS_CACHE;
                if (u == null) {
                    u = readUsersNow();
                    USERS_CACHE = u;
                }
            }
        }
        return u;
    }

    private static Map<String, String> readUsersNow() {
        Map<String, String> map = new HashMap<String, String>();
        try {
            Path passwd = Paths.get("/etc/passwd");
            if (Files.isReadable(passwd)) {
                for (String line : new String(Files.readAllBytes(passwd), StandardCharsets.UTF_8).split("\\R")) {
                    String[] p = line.split(":");
                    if (p.length >= 3) {
                        map.put(p[2], p[0]);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return map;
    }

    private long bootTimeSeconds() {
        long v = BOOT_TIME_SECONDS;
        if (v < 0) {
            synchronized (LinuxProcPsCollector.class) {
                v = BOOT_TIME_SECONDS;
                if (v < 0) {
                    v = readBootTimeSecondsNow();
                    if (v > 0) {
                        BOOT_TIME_SECONDS = v;
                    }
                }
            }
        }
        return v;
    }

    private long readBootTimeSecondsNow() {
        String stat = readText(procRoot.resolve("stat"));
        if (stat != null) {
            for (String line : stat.split("\\R")) {
                if (line.startsWith("btime ")) {
                    return parseLong(line.substring(6).trim(), 0);
                }
            }
        }
        return 0;
    }

    private long totalMemoryKb() {
        long v = TOTAL_MEMORY_KB;
        if (v < 0) {
            synchronized (LinuxProcPsCollector.class) {
                v = TOTAL_MEMORY_KB;
                if (v < 0) {
                    v = readTotalMemoryKbNow();
                    if (v > 0) {
                        TOTAL_MEMORY_KB = v;
                    }
                }
            }
        }
        return v;
    }

    private long readTotalMemoryKbNow() {
        String mem = readText(procRoot.resolve("meminfo"));
        if (mem != null) {
            for (String line : mem.split("\\R")) {
                if (line.startsWith("MemTotal:")) {
                    return parseFirstLong(line.substring(9));
                }
            }
        }
        return 0;
    }

    private static String baseName(String path) {
        if (path == null) {
            return "";
        }
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private static long parseFirstLong(String s) {
        if (s == null) {
            return -1;
        }
        String[] p = s.trim().split("\\s+");
        if (p.length == 0) {
            return -1;
        }
        return parseLong(p[0], -1);
    }

    private static boolean isDigits(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static long parseLong(String s, long fallback) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String readText(Path p) {
        byte[] b = readBytes(p);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(Path p) {
        try {
            if (!Files.isReadable(p)) {
                return null;
            }
            return Files.readAllBytes(p);
        } catch (IOException e) {
            return null;
        }
    }
}
