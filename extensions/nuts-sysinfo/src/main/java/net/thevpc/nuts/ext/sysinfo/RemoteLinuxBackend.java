package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.ext.sysinfo.model.BlockDeviceStats;
import net.thevpc.nuts.ext.sysinfo.model.CpuStats;
import net.thevpc.nuts.ext.sysinfo.model.MemoryStats;
import net.thevpc.nuts.ext.sysinfo.model.MountStats;
import net.thevpc.nuts.ext.sysinfo.model.NetInterfaceStats;
import net.thevpc.nuts.ext.sysinfo.model.StorageStats;
import net.thevpc.nuts.ext.sysinfo.model.SystemInfo;
import net.thevpc.nuts.ext.sysinfo.model.Units;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Linux remote monitoring over a Nuts connection string ({@code ssh://user@host}).
 * Commands execute through Nuts {@code NExec.at(...)} so credentials, ports and
 * connection packets stay in Nuts; procfs/df output is parsed with the same
 * parsers used by the local Linux backend.
 */
public final class RemoteLinuxBackend implements MonitorBackend {
    /** Test seam: runs a POSIX shell script on the target and returns stdout. */
    public interface ShellRunner {
        String run(String script);
    }

    private static final String BACKEND_ID = "remote-nuts-linux";
    private final String connectionString;
    private final ShellRunner runner;
    private final SystemInfo info;
    private final int logicalCores;
    private ProcParsers.ProcStat prevStat;
    private Map<String, ProcParsers.NetCounters> prevNet;
    private Map<String, ProcParsers.DiskCounters> prevDisk;
    private long prevNanos;
    private volatile BackendReading lastReading;
    private volatile String lastError = "";

    public RemoteLinuxBackend(String connectionString) {
        this(connectionString, null);
    }

    public RemoteLinuxBackend(String connectionString, ShellRunner runner) {
        this.connectionString = connectionString == null ? "" : connectionString.trim();
        this.runner = runner != null ? runner : this::runThroughNuts;
        String[] meta = probeInfo();
        if (!lastError.isEmpty()) {
            throw new IllegalStateException("Cannot connect to " + connectionString + ": " + lastError);
        }
        this.logicalCores = Math.max(1, parseInt(meta[4], 1));
        long memBytes = Math.max(0, parseLong(meta[5], 0)) * 1024L;
        this.info = new SystemInfo(meta[0].isBlank() ? this.connectionString : meta[0],
                "Linux (remote)", "LINUX", meta[1], meta[2], meta[3],
                meta[6].isBlank() ? "Remote CPU" : meta[6],
                this.logicalCores, this.logicalCores, memBytes,
                BACKEND_ID, "Remote Linux via Nuts (" + this.connectionString + ")", List.of(),
                SysEnv.javaVersion(), this.connectionString);
    }

    public String connectionString() {
        return connectionString;
    }

    public String lastError() {
        return lastError;
    }

    private String runThroughNuts(String script) {
        return NExec.ofSystem("sh", "-c", script)
                .at(connectionString)
                .grabOutOnly()
                .grabbedOut();
    }

    private String[] probeInfo() {
        String[] fallback = {connectionString, "", "", "", "1", "0", ""};
        try {
            String out = runner.run(""
                    + "printf '@host@'; hostname 2>/dev/null; "
                    + "printf '@os@'; (grep '^PRETTY_NAME=' /etc/os-release 2>/dev/null | cut -d= -f2- | tr -d '\"') || echo Linux; "
                    + "printf '@kernel@'; uname -sr 2>/dev/null; "
                    + "printf '@arch@'; uname -m 2>/dev/null; "
                    + "printf '@cores@'; nproc 2>/dev/null || grep -c ^processor /proc/cpuinfo; "
                    + "printf '@mem@'; grep '^MemTotal:' /proc/meminfo | cut -d: -f2 | tr -d ' kB'; "
                    + "printf '@cpu@'; grep -m1 'model name' /proc/cpuinfo 2>/dev/null | cut -d: -f2-; "
                    + "echo");
            if (out == null || out.isBlank()) {
                lastError = "empty response from " + connectionString;
                return fallback;
            }
            String[] r = fallback.clone();
            for (String line : out.split("\\R")) {
                int a = line.indexOf('@');
                int b = a < 0 ? -1 : line.indexOf('@', a + 1);
                if (a < 0 || b < 0) {
                    continue;
                }
                String key = line.substring(a + 1, b);
                String val = line.substring(b + 1).trim();
                switch (key) {
                    case "host" -> r[0] = val;
                    case "os" -> r[1] = val;
                    case "kernel" -> r[2] = val;
                    case "arch" -> r[3] = val;
                    case "cores" -> r[4] = val;
                    case "mem" -> r[5] = val;
                    case "cpu" -> r[6] = val;
                    default -> {
                    }
                }
            }
            return r;
        } catch (Throwable t) {
            lastError = String.valueOf(t.getMessage());
            return fallback;
        }
    }

    @Override
    public String id() {
        return BACKEND_ID;
    }

    @Override
    public String label() {
        return info.backendLabel();
    }

    @Override
    public SystemInfo info() {
        return info;
    }

    @Override
    public void reset() {
        prevStat = null;
        prevNet = null;
        prevDisk = null;
        prevNanos = 0;
    }

    private static final String SAMPLE_SCRIPT = ""
            + "printf '@stat@\\n'; head -n 32 /proc/stat; "
            + "printf '@mem@\\n'; cat /proc/meminfo; "
            + "printf '@net@\\n'; cat /proc/net/dev; "
            + "printf '@disk@\\n'; cat /proc/diskstats; "
            + "printf '@load@\\n'; cat /proc/loadavg; "
            + "printf '@uptime@\\n'; cat /proc/uptime; "
            + "printf '@df@\\n'; df -Pk 2>/dev/null";

    @Override
    public BackendReading sample() {
        long now = System.nanoTime();
        double seconds = prevNanos == 0 ? 0 : (now - prevNanos) / 1_000_000_000.0;
        long elapsedMillis = prevNanos == 0 ? 0 : Math.max(1, (now - prevNanos) / 1_000_000);
        try {
            String out = runner.run(SAMPLE_SCRIPT);
            if (out == null || out.isBlank()) {
                throw new IllegalStateException("empty response from " + connectionString);
            }
            Map<String, String> sections = parseSections(out);
            ProcParsers.ProcStat stat = ProcParsers.parseProcStat(sections.getOrDefault("stat", ""));
            ProcParsers.CpuUsage usage = ProcParsers.computeCpuUsage(prevStat, stat);
            prevStat = stat;
            double[] coreUsage = usage.coreUsagePercent();
            if (coreUsage.length < logicalCores) {
                double[] grown = new double[logicalCores];
                System.arraycopy(coreUsage, 0, grown, 0, coreUsage.length);
                coreUsage = grown;
            }
            ProcParsers.LoadInfo load = ProcParsers.parseLoadAvg(sections.getOrDefault("load", ""));
            double uptime = ProcParsers.parseUptimeSeconds(sections.getOrDefault("uptime", ""));
            CpuStats cpu = new CpuStats(usage.usagePercent(), usage.userPercent(), usage.systemPercent(),
                    usage.iowaitPercent(), usage.stealPercent(), usage.idlePercent(), coreUsage,
                    Double.NaN, Double.NaN, Double.NaN, load.load1(), load.load5(), load.load15(),
                    load.total(), load.running());
            MemoryStats memory = ProcParsers.parseMeminfo(sections.getOrDefault("mem", ""));

            List<ProcParsers.NetCounters> netNow = ProcParsers.parseNetDev(sections.getOrDefault("net", ""));
            Map<String, ProcParsers.NetCounters> netMap = new LinkedHashMap<>();
            List<NetInterfaceStats> networks = new ArrayList<>();
            for (ProcParsers.NetCounters c : netNow) {
                netMap.put(c.name(), c);
                if (c.name().equals("lo")) {
                    continue;
                }
                if (c.rxBytes() == 0 && c.txBytes() == 0) {
                    continue;
                }
                double rxRate = 0;
                double txRate = 0;
                if (seconds > 0 && prevNet != null) {
                    ProcParsers.NetCounters p = prevNet.get(c.name());
                    if (p != null) {
                        rxRate = rate(c.rxBytes() - p.rxBytes(), seconds);
                        txRate = rate(c.txBytes() - p.txBytes(), seconds);
                    }
                }
                networks.add(new NetInterfaceStats(c.name(), c.name(), false, true, "", "", "",
                        1500, 0, c.rxBytes(), c.txBytes(), rxRate, txRate,
                        c.rxPackets(), c.txPackets(), c.rxErrors(), c.txErrors(), c.rxDropped(), c.txDropped()));
            }
            prevNet = netMap;

            Map<String, ProcParsers.DiskCounters> diskNow = ProcParsers.parseDiskStats(sections.getOrDefault("disk", ""));
            List<BlockDeviceStats> blocks = new ArrayList<>();
            double totalRead = 0;
            double totalWrite = 0;
            for (Map.Entry<String, ProcParsers.DiskCounters> en : diskNow.entrySet()) {
                String name = en.getKey();
                if (!isWholeBlockDevice(name, diskNow)) {
                    continue;
                }
                ProcParsers.DiskCounters c = en.getValue();
                double readBps = 0;
                double writeBps = 0;
                double util = 0;
                double readIops = 0;
                double writeIops = 0;
                if (seconds > 0 && prevDisk != null) {
                    ProcParsers.DiskCounters p = prevDisk.get(name);
                    if (p != null) {
                        readBps = rate(c.readBytes() - p.readBytes(), seconds);
                        writeBps = rate(c.writtenBytes() - p.writtenBytes(), seconds);
                        readIops = rate(c.readsCompleted() - p.readsCompleted(), seconds);
                        writeIops = rate(c.writesCompleted() - p.writesCompleted(), seconds);
                        util = Units.clamp(Math.max(0, c.ioMillis() - p.ioMillis()) * 100.0 / elapsedMillis, 0, 100);
                    }
                }
                blocks.add(new BlockDeviceStats(name, readBps, writeBps, util, readIops, writeIops,
                        c.readBytes(), c.writtenBytes()));
                totalRead += readBps;
                totalWrite += writeBps;
            }
            prevDisk = diskNow;
            prevNanos = now;

            List<MountStats> mounts = parseDf(sections.getOrDefault("df", ""));
            BackendReading reading = new BackendReading((long) Math.max(0, Math.round(uptime)), cpu, memory,
                    networks, new StorageStats(blocks, mounts, totalRead, totalWrite));
            lastReading = reading;
            lastError = "";
            return reading;
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
            throw new IllegalStateException("Remote sample failed for " + connectionString + ": " + lastError, t);
        }
    }

    static Map<String, String> parseSections(String output) {
        Map<String, String> map = new HashMap<>();
        String current = null;
        StringBuilder sb = new StringBuilder();
        for (String line : output.split("\\R", -1)) {
            String t = line.trim();
            if (t.startsWith("@") && t.endsWith("@") && t.length() > 2 && t.indexOf('@', 1) == t.length() - 1) {
                if (current != null) {
                    map.put(current, sb.toString());
                }
                current = t.substring(1, t.length() - 1);
                sb.setLength(0);
            } else if (current != null) {
                sb.append(line).append('\n');
            }
        }
        if (current != null) {
            map.put(current, sb.toString());
        }
        return map;
    }

    private static boolean isWholeBlockDevice(String name, Map<String, ProcParsers.DiskCounters> all) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.startsWith("loop") || lower.startsWith("ram") || lower.startsWith("sr")
                || lower.startsWith("dm-") || lower.startsWith("zram") || lower.startsWith("nbd")) {
            return false;
        }
        // Skip partitions when their parent device is present (sda1 -> sda, nvme0n1p1 -> nvme0n1).
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(.*?)(p?)(\\d+)$").matcher(name);
        if (m.matches() && !m.group(2).isEmpty()) {
            if (all.containsKey(m.group(1))) {
                return false;
            }
        } else if (m.matches()) {
            if (all.containsKey(m.group(1))) {
                return false;
            }
        }
        return true;
    }

    public static List<MountStats> parseDf(String output) {
        List<MountStats> result = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return result;
        }
        for (String line : output.split("\\R")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("Filesystem")) {
                continue;
            }
            String[] p = t.split("\\s+", 6);
            if (p.length < 6) {
                continue;
            }
            try {
                long blocks = Long.parseLong(p[1]);
                long used = Long.parseLong(p[2]);
                long avail = Long.parseLong(p[3]);
                long total = blocks * 1024L;
                if (total <= 0) {
                    continue;
                }
                String mount = p[5];
                String dev = p[0];
                if (dev.equals("tmpfs") || dev.equals("devtmpfs") || dev.equals("proc")
                        || dev.equals("sysfs") || dev.equals("cgroup2") || dev.equals("overlay")
                        || mount.equals("/dev") || mount.startsWith("/dev/") || mount.startsWith("/snap/")
                        || mount.startsWith("/run/") || mount.startsWith("/sys/") || mount.startsWith("/proc/")) {
                    continue;
                }
                result.add(new MountStats(mount, p[0], "", total, used * 1024L, avail * 1024L, ""));
            } catch (NumberFormatException ignored) {
            }
        }
        result.sort((a, b) -> {
            if (a.mountPoint().equals("/")) {
                return -1;
            }
            if (b.mountPoint().equals("/")) {
                return 1;
            }
            return a.mountPoint().compareTo(b.mountPoint());
        });
        return result;
    }

    private static double rate(double delta, double seconds) {
        return delta <= 0 || seconds <= 0 ? 0 : delta / seconds;
    }

    private static long parseLong(String s, long fallback) {
        try {
            return Long.parseLong(s == null ? "" : s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int parseInt(String s, int fallback) {
        return (int) parseLong(s, fallback);
    }
}
