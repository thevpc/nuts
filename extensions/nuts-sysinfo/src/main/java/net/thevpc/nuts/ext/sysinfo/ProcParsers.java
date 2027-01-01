package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.MemoryStats;
import net.thevpc.nuts.ext.sysinfo.model.Units;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pure parsers for the Linux {@code /proc} and {@code /sys} text interfaces. */
public final class ProcParsers {
    private ProcParsers() {
    }

    public static final class CpuTimes {
        public long user;
        public long nice;
        public long system;
        public long idle;
        public long iowait;
        public long irq;
        public long softirq;
        public long steal;

        public long total() {
            return user + nice + system + idle + iowait + irq + softirq + steal;
        }

        public long busy() {
            return total() - idle - iowait;
        }
    }

    public record ProcStat(CpuTimes total, List<CpuTimes> cores) {
        public ProcStat {
            cores = cores == null ? List.of() : List.copyOf(cores);
        }
    }

    public record CpuUsage(double usagePercent, double userPercent, double systemPercent,
                           double iowaitPercent, double stealPercent, double idlePercent,
                           double[] coreUsagePercent) {
        public CpuUsage {
            coreUsagePercent = coreUsagePercent == null ? new double[0] : coreUsagePercent;
        }

        public static CpuUsage zero(int cores) {
            return new CpuUsage(0, 0, 0, 0, 0, 100, new double[Math.max(0, cores)]);
        }
    }

    public record NetCounters(String name, long rxBytes, long txBytes, long rxPackets, long txPackets,
                              long rxErrors, long txErrors, long rxDropped, long txDropped) {
    }

    public record DiskCounters(String name, long readsCompleted, long sectorsRead, long writesCompleted,
                               long sectorsWritten, long ioMillis) {
        public long readBytes() {
            return sectorsRead * 512L;
        }

        public long writtenBytes() {
            return sectorsWritten * 512L;
        }
    }

    public record LoadInfo(double load1, double load5, double load15, long running, long total, long lastPid) {
        public static LoadInfo empty() {
            return new LoadInfo(Double.NaN, Double.NaN, Double.NaN, -1, -1, -1);
        }
    }

    public record MountEntry(String mountPoint, String device, String fsType) {
    }

    public static ProcStat parseProcStat(String text) {
        CpuTimes total = null;
        List<CpuTimes> cores = new ArrayList<>();
        if (text == null) {
            return new ProcStat(new CpuTimes(), List.of());
        }
        for (String line : text.split("\\R")) {
            if (!line.startsWith("cpu")) {
                continue;
            }
            String[] p = line.trim().split("\\s+");
            if (p.length < 5) {
                continue;
            }
            boolean aggregate = p[0].equals("cpu");
            if (!aggregate && !isCoreName(p[0])) {
                continue;
            }
            CpuTimes t = new CpuTimes();
            t.user = num(p, 1);
            t.nice = num(p, 2);
            t.system = num(p, 3);
            t.idle = num(p, 4);
            t.iowait = num(p, 5);
            t.irq = num(p, 6);
            t.softirq = num(p, 7);
            t.steal = num(p, 8);
            if (aggregate) {
                total = t;
            } else {
                cores.add(t);
            }
        }
        return new ProcStat(total == null ? new CpuTimes() : total, cores);
    }

    private static boolean isCoreName(String name) {
        if (name.length() <= 3) {
            return false;
        }
        for (int i = 3; i < name.length(); i++) {
            if (!Character.isDigit(name.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public static CpuUsage computeCpuUsage(ProcStat prev, ProcStat cur) {
        if (cur == null) {
            return CpuUsage.zero(0);
        }
        int n = cur.cores().size();
        if (prev == null) {
            return CpuUsage.zero(n);
        }
        Delta d = delta(prev.total(), cur.total());
        double[] cores = new double[n];
        for (int i = 0; i < n; i++) {
            CpuTimes p = i < prev.cores().size() ? prev.cores().get(i) : null;
            cores[i] = p == null ? 0 : delta(p, cur.cores().get(i)).usagePercent();
        }
        return new CpuUsage(d.usagePercent(), d.userPercent(), d.systemPercent(), d.iowaitPercent(),
                d.stealPercent(), d.idlePercent(), cores);
    }

    private static Delta delta(CpuTimes prev, CpuTimes cur) {
        if (prev == null || cur == null) {
            return new Delta();
        }
        long dUser = Math.max(0, (cur.user - prev.user) + (cur.nice - prev.nice));
        long dSystem = Math.max(0, (cur.system - prev.system) + (cur.irq - prev.irq) + (cur.softirq - prev.softirq));
        long dIdle = Math.max(0, cur.idle - prev.idle);
        long dIowait = Math.max(0, cur.iowait - prev.iowait);
        long dSteal = Math.max(0, cur.steal - prev.steal);
        long dTotal = dUser + dSystem + dIdle + dIowait + dSteal;
        if (dTotal <= 0) {
            return new Delta();
        }
        Delta d = new Delta();
        d.userPercent = pct(dUser, dTotal);
        d.systemPercent = pct(dSystem, dTotal);
        d.idlePercent = pct(dIdle, dTotal);
        d.iowaitPercent = pct(dIowait, dTotal);
        d.stealPercent = pct(dSteal, dTotal);
        d.usagePercent = pct(Math.max(0, dTotal - dIdle - dIowait), dTotal);
        return d;
    }

    private static double pct(long value, long total) {
        return Units.clamp(value * 100.0 / total, 0, 100);
    }

    private static final class Delta {
        double usagePercent;
        double userPercent;
        double systemPercent;
        double idlePercent = 100;
        double iowaitPercent;
        double stealPercent;

        double usagePercent() {
            return usagePercent;
        }

        double userPercent() {
            return userPercent;
        }

        double systemPercent() {
            return systemPercent;
        }

        double idlePercent() {
            return idlePercent;
        }

        double iowaitPercent() {
            return iowaitPercent;
        }

        double stealPercent() {
            return stealPercent;
        }
    }

    private static long num(String[] p, int i) {
        if (i >= p.length) {
            return 0;
        }
        try {
            return Long.parseLong(p[i]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static MemoryStats parseMeminfo(String text) {
        Map<String, Long> kb = new LinkedHashMap<>();
        if (text == null) {
            return MemoryStats.empty();
        }
        for (String line : text.split("\\R")) {
            int c = line.indexOf(':');
            if (c <= 0) {
                continue;
            }
            String key = line.substring(0, c).trim();
            String[] rest = line.substring(c + 1).trim().split("\\s+");
            if (rest.length == 0 || rest[0].isEmpty()) {
                continue;
            }
            try {
                kb.put(key, Long.parseLong(rest[0]));
            } catch (NumberFormatException ignored) {
            }
        }
        long total = kb.getOrDefault("MemTotal", 0L) * 1024L;
        if (total <= 0) {
            return MemoryStats.empty();
        }
        long free = kb.getOrDefault("MemFree", 0L) * 1024L;
        long buffers = kb.getOrDefault("Buffers", 0L) * 1024L;
        long cachedRaw = kb.getOrDefault("Cached", 0L) * 1024L;
        long reclaimable = kb.getOrDefault("SReclaimable", 0L) * 1024L;
        long shmem = kb.getOrDefault("Shmem", 0L) * 1024L;
        long cached = Math.max(0, cachedRaw + reclaimable - shmem);
        long available = kb.containsKey("MemAvailable")
                ? kb.get("MemAvailable") * 1024L
                : Math.min(total, free + buffers + cached);
        available = Math.max(0, Math.min(total, available));
        long used = Math.max(0, total - available);
        long swapTotal = kb.getOrDefault("SwapTotal", 0L) * 1024L;
        long swapFree = kb.getOrDefault("SwapFree", 0L) * 1024L;
        long swapUsed = Math.max(0, swapTotal - swapFree);
        return new MemoryStats(total, used, available, free, cached, buffers, swapTotal, swapUsed, swapFree);
    }

    public static List<NetCounters> parseNetDev(String text) {
        List<NetCounters> result = new ArrayList<>();
        if (text == null) {
            return result;
        }
        String[] lines = text.split("\\R");
        for (int i = 2; i < lines.length; i++) {
            String line = lines[i];
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = line.substring(0, colon).trim();
            String[] f = line.substring(colon + 1).trim().split("\\s+");
            if (name.isEmpty() || f.length < 12) {
                continue;
            }
            try {
                result.add(new NetCounters(name,
                        Long.parseLong(f[0]), Long.parseLong(f[8]),
                        Long.parseLong(f[1]), Long.parseLong(f[9]),
                        Long.parseLong(f[2]), Long.parseLong(f[10]),
                        Long.parseLong(f[3]), Long.parseLong(f[11])));
            } catch (NumberFormatException ignored) {
            }
        }
        return result;
    }

    public static Map<String, DiskCounters> parseDiskStats(String text) {
        Map<String, DiskCounters> result = new LinkedHashMap<>();
        if (text == null) {
            return result;
        }
        for (String line : text.split("\\R")) {
            String[] p = line.trim().split("\\s+");
            if (p.length < 14) {
                continue;
            }
            String name = p[2];
            try {
                result.put(name, new DiskCounters(name,
                        Long.parseLong(p[3]), Long.parseLong(p[5]),
                        Long.parseLong(p[7]), Long.parseLong(p[9]),
                        Long.parseLong(p[12])));
            } catch (NumberFormatException ignored) {
            }
        }
        return result;
    }

    public static LoadInfo parseLoadAvg(String text) {
        if (text == null) {
            return LoadInfo.empty();
        }
        String[] p = text.trim().split("\\s+");
        if (p.length < 4) {
            return LoadInfo.empty();
        }
        try {
            double l1 = Double.parseDouble(p[0]);
            double l5 = Double.parseDouble(p[1]);
            double l15 = Double.parseDouble(p[2]);
            long running = -1;
            long total = -1;
            String[] rt = p[3].split("/");
            if (rt.length == 2) {
                running = Long.parseLong(rt[0]);
                total = Long.parseLong(rt[1]);
            }
            long lastPid = p.length > 4 ? Long.parseLong(p[4]) : -1;
            return new LoadInfo(l1, l5, l15, running, total, lastPid);
        } catch (NumberFormatException e) {
            return LoadInfo.empty();
        }
    }

    public static double parseUptimeSeconds(String text) {
        if (text == null) {
            return 0;
        }
        String[] p = text.trim().split("\\s+");
        if (p.length == 0) {
            return 0;
        }
        try {
            return Double.parseDouble(p[0]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static List<MountEntry> parseMountInfo(String text) {
        List<MountEntry> result = new ArrayList<>();
        if (text == null) {
            return result;
        }
        for (String line : text.split("\\R")) {
            String[] p = line.trim().split("\\s+");
            if (p.length < 10) {
                continue;
            }
            int sep = -1;
            for (int i = 6; i < p.length; i++) {
                if (p[i].equals("-")) {
                    sep = i;
                    break;
                }
            }
            if (sep < 0 || sep + 2 >= p.length) {
                continue;
            }
            String mountPoint = decodeMountField(p[4]);
            String fsType = p[sep + 1];
            String source = decodeMountField(p[sep + 2]);
            result.add(new MountEntry(mountPoint, source, fsType));
        }
        return result;
    }

    public static String decodeMountField(String s) {
        if (s == null || s.indexOf('\\') < 0) {
            return s == null ? "" : s;
        }
        return s.replace("\\040", " ").replace("\\011", "\t").replace("\\012", "\n").replace("\\134", "\\");
    }
}
