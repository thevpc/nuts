package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.BlockDeviceStats;
import net.thevpc.nuts.ext.sysinfo.model.CpuStats;
import net.thevpc.nuts.ext.sysinfo.model.MemoryStats;
import net.thevpc.nuts.ext.sysinfo.model.MountStats;
import net.thevpc.nuts.ext.sysinfo.model.NetInterfaceStats;
import net.thevpc.nuts.ext.sysinfo.model.StorageStats;
import net.thevpc.nuts.ext.sysinfo.model.SystemInfo;
import net.thevpc.nuts.ext.sysinfo.model.Units;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Linux backend built on the kernel's stable text interfaces:
 * {@code /proc/stat}, {@code /proc/meminfo}, {@code /proc/net/dev},
 * {@code /proc/diskstats}, {@code /proc/self/mountinfo} and a handful of
 * {@code /sys} sensor files. No native library, no polling subprocess per tick.
 */
public final class LinuxBackend implements MonitorBackend {
    private static final Set<String> PSEUDO_FS = Set.of(
            "proc", "sysfs", "devtmpfs", "devpts", "cgroup", "cgroup2", "pstore", "bpf", "tracefs",
            "debugfs", "securityfs", "configfs", "autofs", "mqueue", "hugetlbfs", "fusectl", "rpc_pipefs",
            "nsfs", "efivarfs", "selinuxfs", "ramfs", "squashfs", "binfmt_misc", "fuse.portal", "fuse.gvfsd-fuse");
    private static final Set<String> REAL_FS = Set.of(
            "ext2", "ext3", "ext4", "xfs", "btrfs", "zfs", "vfat", "fat", "ntfs", "ntfs3", "exfat",
            "fuseblk", "f2fs", "jfs", "reiserfs", "hfs", "hfsplus", "apfs", "ufs", "iso9660", "udf", "overlay");

    private final Path root;
    private final String backendId = "linux-procfs";
    private final String backendLabel = "Linux procfs + sysfs";
    private final SystemInfo info;
    private final int logicalCores;
    private final String cpuModel;
    private final List<Path> frequencyPaths;
    private final Path maxFrequencyPath;
    private final Path temperaturePath;
    private final List<String> blockDeviceNames;
    private final Path procStat;
    private final Path procMeminfo;
    private final Path procNetDev;
    private final Path procDiskstats;
    private final Path procMountinfo;
    private final Path procLoadavg;
    private final Path procUptime;
    private final Path procCpuinfo;

    private ProcParsers.ProcStat prevStat;
    private Map<String, ProcParsers.NetCounters> prevNet;
    private Map<String, ProcParsers.DiskCounters> prevDisk;
    private long prevNanos;
    private Map<String, NetworkSupport.AdapterInfo> networkMap;
    private int networkMapAge;
    private List<MountStats> cachedMounts = List.of();
    private int mountAge = 1000;

    public LinuxBackend() {
        this(Paths.get("/"));
    }

    public LinuxBackend(Path root) {
        this.root = root == null ? Paths.get("/") : root;
        this.procStat = this.root.resolve("proc/stat");
        this.procMeminfo = this.root.resolve("proc/meminfo");
        this.procNetDev = this.root.resolve("proc/net/dev");
        this.procDiskstats = this.root.resolve("proc/diskstats");
        this.procMountinfo = this.root.resolve("proc/self/mountinfo");
        this.procLoadavg = this.root.resolve("proc/loadavg");
        this.procUptime = this.root.resolve("proc/uptime");
        this.procCpuinfo = this.root.resolve("proc/cpuinfo");

        String[] cpuInfo = readCpuInfo();
        this.cpuModel = cpuInfo[0];
        this.logicalCores = Math.max(1, Runtime.getRuntime().availableProcessors());
        int physical = Math.max(1, parseIntOr(cpuInfo[1], logicalCores));
        List<Path> freqPaths = new ArrayList<>();
        for (int i = 0; i < logicalCores; i++) {
            Path cur = firstReadable(
                    this.root.resolve("sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq"),
                    this.root.resolve("sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_cur_freq"));
            if (cur != null) {
                freqPaths.add(cur);
            }
        }
        if (freqPaths.isEmpty()) {
            Path avg = this.root.resolve("sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_avg_freq");
            if (Files.isReadable(avg)) {
                freqPaths.add(avg);
            }
        }
        this.frequencyPaths = List.copyOf(freqPaths);
        this.maxFrequencyPath = firstReadable(
                this.root.resolve("sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq"),
                this.root.resolve("sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq"));
        this.temperaturePath = findCpuTemperatureSensor();
        this.blockDeviceNames = scanBlockDevices();
        this.info = BackendSupport.info(backendId, backendLabel, cpuModel, physical, logicalCores, totalMemory());
    }

    private long totalMemory() {
        MemoryStats m = ProcParsers.parseMeminfo(read(procMeminfo));
        return m.totalBytes() > 0 ? m.totalBytes() : SysEnv.totalMemoryFromNuts();
    }

    @Override
    public String id() {
        return backendId;
    }

    @Override
    public String label() {
        return backendLabel;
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
        mountAge = 1000;
    }

    @Override
    public BackendReading sample() {
        long now = System.nanoTime();
        double seconds = prevNanos == 0 ? 0 : (now - prevNanos) / 1_000_000_000.0;
        long elapsedMillis = prevNanos == 0 ? 0 : Math.max(1, (now - prevNanos) / 1_000_000);

        // ---- CPU ----------------------------------------------------------------
        ProcParsers.ProcStat stat = ProcParsers.parseProcStat(read(procStat));
        ProcParsers.CpuUsage usage = ProcParsers.computeCpuUsage(prevStat, stat);
        // On the very first call prevStat is null: computeCpuUsage returns zeros and we keep the baseline.
        prevStat = stat;
        double[] coreUsage = usage.coreUsagePercent();
        if (coreUsage.length < logicalCores) {
            double[] grown = new double[logicalCores];
            System.arraycopy(coreUsage, 0, grown, 0, coreUsage.length);
            coreUsage = grown;
        }
        ProcParsers.LoadInfo load = ProcParsers.parseLoadAvg(read(procLoadavg));
        double uptime = ProcParsers.parseUptimeSeconds(read(procUptime));
        double freq = readFrequency();
        double temp = readTemperature();
        CpuStats cpu = new CpuStats(usage.usagePercent(), usage.userPercent(), usage.systemPercent(),
                usage.iowaitPercent(), usage.stealPercent(), usage.idlePercent(), coreUsage,
                freq, readMaxFrequency(), temp, load.load1(), load.load5(), load.load15(),
                load.total(), load.running());

        // ---- Memory -------------------------------------------------------------
        MemoryStats memory = ProcParsers.parseMeminfo(read(procMeminfo));

        // ---- Network ------------------------------------------------------------
        if (networkMap == null || ++networkMapAge >= 60) {
            networkMap = NetworkSupport.snapshot();
            networkMapAge = 0;
        }
        List<ProcParsers.NetCounters> netNow = ProcParsers.parseNetDev(read(procNetDev));
        Map<String, ProcParsers.NetCounters> netMap = new LinkedHashMap<>();
        List<NetInterfaceStats> networks = new ArrayList<>(netNow.size());
        for (ProcParsers.NetCounters c : netNow) {
            netMap.put(c.name(), c);
            NetworkSupport.AdapterInfo a = NetworkSupport.find(networkMap, c.name());
            boolean loopback = a.loopback() || c.name().equals("lo");
            if (loopback) {
                continue;
            }
            boolean carrier = carrierUp(c.name());
            if (!carrier && c.rxBytes() == 0 && c.txBytes() == 0) {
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
            networks.add(new NetInterfaceStats(c.name(), a.displayName(), false, a.up() && carrier, a.mac(), a.ipv4(), a.ipv6(),
                    a.mtu(), a.speedMbps(), c.rxBytes(), c.txBytes(), rxRate, txRate,
                    c.rxPackets(), c.txPackets(), c.rxErrors(), c.txErrors(), c.rxDropped(), c.txDropped()));
        }
        prevNet = netMap;

        // ---- Storage ------------------------------------------------------------
        Map<String, ProcParsers.DiskCounters> diskNow = ProcParsers.parseDiskStats(read(procDiskstats));
        List<BlockDeviceStats> blockDevices = new ArrayList<>();
        double totalRead = 0;
        double totalWrite = 0;
        for (String name : blockDeviceNames) {
            ProcParsers.DiskCounters c = diskNow.get(name);
            if (c == null) {
                continue;
            }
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
                    long ioDelta = Math.max(0, c.ioMillis() - p.ioMillis());
                    util = Units.clamp(ioDelta * 100.0 / elapsedMillis, 0, 100);
                }
            }
            blockDevices.add(new BlockDeviceStats(name, readBps, writeBps, util, readIops, writeIops,
                    c.readBytes(), c.writtenBytes()));
            totalRead += readBps;
            totalWrite += writeBps;
        }
        prevDisk = diskNow;
        prevNanos = now;

        if (mountAge >= 5) {
            cachedMounts = readMounts(blockDeviceNames);
            mountAge = 0;
        } else {
            mountAge++;
        }
        StorageStats storage = new StorageStats(blockDevices, cachedMounts, totalRead, totalWrite);

        return new BackendReading((long) Math.max(0, Math.round(uptime)), cpu, memory, networks, storage);
    }

    /** Reads the kernel carrier flag for an interface; true when unknown. */
    private boolean carrierUp(String iface) {
        Path p = root.resolve("sys/class/net").resolve(iface).resolve("carrier");
        if (!Files.isReadable(p)) {
            return true;
        }
        long v = readLong(p, -1);
        return v != 0;
    }

    private static double rate(double delta, double seconds) {
        if (delta <= 0 || seconds <= 0) {
            return 0;
        }
        return delta / seconds;
    }

    private double readFrequency() {
        if (!frequencyPaths.isEmpty()) {
            long sum = 0;
            int count = 0;
            for (Path p : frequencyPaths) {
                long khz = readLong(p, -1);
                if (khz > 0) {
                    sum += khz;
                    count++;
                }
            }
            if (count > 0) {
                return sum / (1000.0 * count);
            }
        }
        String cpuinfo = read(procCpuinfo);
        int idx = cpuinfo.indexOf("cpu MHz");
        if (idx >= 0) {
            int nl = cpuinfo.indexOf('\n', idx);
            String line = nl < 0 ? cpuinfo.substring(idx) : cpuinfo.substring(idx, nl);
            int colon = line.indexOf(':');
            if (colon >= 0) {
                try {
                    double mhz = Double.parseDouble(line.substring(colon + 1).trim());
                    if (mhz > 0) {
                        return mhz;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return Double.NaN;
    }

    private double readMaxFrequency() {
        if (maxFrequencyPath != null) {
            long khz = readLong(maxFrequencyPath, -1);
            if (khz > 0) {
                return khz / 1000.0;
            }
        }
        return Double.NaN;
    }

    private double readTemperature() {
        if (temperaturePath == null) {
            return Double.NaN;
        }
        long milli = readLong(temperaturePath, -1);
        if (milli <= 0) {
            return Double.NaN;
        }
        double v = milli / 1000.0;
        return (v > -50 && v < 200) ? v : Double.NaN;
    }

    private List<MountStats> readMounts(List<String> devices) {
        List<MountStats> result = new ArrayList<>();
        Set<String> seenMounts = new HashSet<>();
        for (ProcParsers.MountEntry e : ProcParsers.parseMountInfo(read(procMountinfo))) {
            String fs = e.fsType().toLowerCase(Locale.ROOT);
            if (PSEUDO_FS.contains(fs)) {
                continue;
            }
            boolean realDevice = e.device().startsWith("/dev/") || e.device().startsWith("/dev/");
            boolean realFs = REAL_FS.contains(fs);
            if (!realDevice && !(realFs && (fs.equals("overlay") || e.mountPoint().equals("/")))) {
                continue;
            }
            if (!seenMounts.add(e.mountPoint())) {
                continue;
            }
            File f = new File(e.mountPoint());
            long total = f.getTotalSpace();
            long free = f.getFreeSpace();
            long usable = f.getUsableSpace();
            if (total <= 0) {
                continue;
            }
            long used = Math.max(0, total - free);
            long available = Math.max(0, usable);
            result.add(new MountStats(e.mountPoint(), e.device(), e.fsType(), total, used, available,
                    matchBlockDevice(e.device(), devices)));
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

    private static String matchBlockDevice(String device, List<String> devices) {
        if (device == null || !device.startsWith("/dev/")) {
            return "";
        }
        String base = device;
        try {
            Path p = Path.of(device);
            if (Files.exists(p)) {
                base = p.toRealPath().getFileName().toString();
            } else {
                base = p.getFileName().toString();
            }
        } catch (Exception ignored) {
            int slash = device.lastIndexOf('/');
            base = slash >= 0 ? device.substring(slash + 1) : device;
        }
        String match = "";
        for (String d : devices) {
            if (base.equals(d) || base.startsWith(d)) {
                if (d.length() > match.length()) {
                    match = d;
                }
            }
        }
        return match;
    }

    private String read(Path path) {
        try {
            return Files.readString(path);
        } catch (Exception e) {
            return "";
        }
    }

    private static long readLong(Path path, long fallback) {
        try {
            String s = Files.readString(path).trim();
            return Long.parseLong(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int parseIntOr(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private Path firstReadable(Path... candidates) {
        for (Path p : candidates) {
            if (Files.isReadable(p)) {
                return p;
            }
        }
        return null;
    }

    private String[] readCpuInfo() {
        String model = "Unknown processor";
        Set<String> physicalCores = new HashSet<>();
        String physicalId = null;
        String coreId = null;
        String text = read(procCpuinfo);
        for (String line : text.split("\\R")) {
            int c = line.indexOf(':');
            if (c <= 0) {
                continue;
            }
            String k = line.substring(0, c).trim();
            String v = line.substring(c + 1).trim();
            switch (k) {
                case "model name" -> {
                    if (model.equals("Unknown processor") && !v.isEmpty()) {
                        model = v;
                    }
                }
                case "physical id" -> physicalId = v;
                case "core id" -> coreId = v;
                default -> {
                }
            }
            if (physicalId != null && coreId != null && !physicalCores.contains(physicalId + ":" + coreId)) {
                physicalCores.add(physicalId + ":" + coreId);
                physicalId = null;
                coreId = null;
            }
        }
        int physical = physicalCores.isEmpty() ? Runtime.getRuntime().availableProcessors() : physicalCores.size();
        return new String[]{model, String.valueOf(physical)};
    }

    private Path findCpuTemperatureSensor() {
        Path hwmonRoot = root.resolve("sys/class/hwmon");
        if (Files.isDirectory(hwmonRoot)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(hwmonRoot, "hwmon*")) {
                for (Path hw : ds) {
                    String name = firstLine(hw.resolve("name")).toLowerCase(Locale.ROOT);
                    if (!(name.contains("coretemp") || name.contains("k10temp") || name.contains("zenpower")
                            || name.contains("cpu_thermal") || name.contains("cpu-thermal") || name.contains("soc_thermal"))) {
                        continue;
                    }
                    Path best = null;
                    Path first = null;
                    for (int i = 1; i <= 32; i++) {
                        Path input = hw.resolve("temp" + i + "_input");
                        if (!Files.isReadable(input)) {
                            continue;
                        }
                        if (first == null) {
                            first = input;
                        }
                        String label = firstLine(hw.resolve("temp" + i + "_label")).toLowerCase(Locale.ROOT);
                        if (label.contains("package") || label.equals("tctl") || label.equals("tdie")
                                || label.contains("tccd") || label.equals("cpu")) {
                            best = input;
                            break;
                        }
                    }
                    if (best != null) {
                        return best;
                    }
                    if (first != null) {
                        return first;
                    }
                }
            } catch (IOException ignored) {
            }
        }
        Path thermal = root.resolve("sys/class/thermal");
        if (Files.isDirectory(thermal)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(thermal, "thermal_zone*")) {
                for (Path zone : ds) {
                    String type = firstLine(zone.resolve("type")).toLowerCase(Locale.ROOT);
                    Path temp = zone.resolve("temp");
                    if (Files.isReadable(temp) && (type.contains("x86_pkg_temp") || type.contains("cpu")
                            || type.contains("soc") || type.contains("acpitz"))) {
                        return temp;
                    }
                }
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    private String firstLine(Path p) {
        if (!Files.isReadable(p)) {
            return "";
        }
        try {
            String s = Files.readString(p).trim();
            int nl = s.indexOf('\n');
            return nl >= 0 ? s.substring(0, nl).trim() : s;
        } catch (Exception e) {
            return "";
        }
    }

    private List<String> scanBlockDevices() {
        List<String> physical = new ArrayList<>();
        List<String> virtual = new ArrayList<>();
        Path sysBlock = root.resolve("sys/block");
        if (Files.isDirectory(sysBlock)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(sysBlock)) {
                for (Path p : ds) {
                    String name = p.getFileName().toString();
                    if (!isWholeDiskName(name)) {
                        continue;
                    }
                    if (name.startsWith("dm-") || name.startsWith("md")) {
                        virtual.add(name);
                    } else {
                        physical.add(name);
                    }
                }
            } catch (IOException ignored) {
            }
        }
        physical.sort(String::compareTo);
        virtual.sort(String::compareTo);
        if (!physical.isEmpty()) {
            return physical;
        }
        if (!virtual.isEmpty()) {
            return virtual;
        }
        // Last resort: derive names from /proc/diskstats itself.
        List<String> fallback = new ArrayList<>();
        for (String name : ProcParsers.parseDiskStats(read(procDiskstats)).keySet()) {
            if (isWholeDiskName(name)) {
                fallback.add(name);
            }
        }
        fallback.sort(String::compareTo);
        return fallback;
    }

    private static boolean isWholeDiskName(String name) {
        return name.matches("(sd[a-z]+|vd[a-z]+|xvd[a-z]+|hd[a-z]+|nvme\\d+n\\d+|mmcblk\\d+|md\\d+|dm-\\d+)");
    }
}
