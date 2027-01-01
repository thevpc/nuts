package net.thevpc.nuts.ext.sysinfo;

import com.sun.management.OperatingSystemMXBean;
import net.thevpc.nuts.ext.sysinfo.model.CpuStats;
import net.thevpc.nuts.ext.sysinfo.model.MemoryStats;
import net.thevpc.nuts.ext.sysinfo.model.MountStats;
import net.thevpc.nuts.ext.sysinfo.model.NetInterfaceStats;
import net.thevpc.nuts.ext.sysinfo.model.StorageStats;
import net.thevpc.nuts.ext.sysinfo.model.SystemInfo;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Portable last-resort backend using only JDK management beans and
 * {@link File} space queries. It needs no subprocess and works on any OS, but
 * exposes no per-disk I/O, network throughput, temperature or per-core load.
 */
public final class JvmBackend implements MonitorBackend {
    private static final String BACKEND_ID = "jvm-mxbean";
    private static final String BACKEND_LABEL = "JVM management fallback";
    private final SystemInfo info;
    private final OperatingSystemMXBean osBean;
    private final int cores;
    private Map<String, NetworkSupport.AdapterInfo> networkMap;

    public JvmBackend() {
        java.lang.management.OperatingSystemMXBean raw = ManagementFactory.getOperatingSystemMXBean();
        this.osBean = raw instanceof OperatingSystemMXBean b ? b : null;
        this.cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        long total = osBean != null ? osBean.getTotalMemorySize() : Runtime.getRuntime().maxMemory();
        String model = System.getenv("PROCESSOR_IDENTIFIER");
        if (model == null || model.isBlank()) {
            model = "Unknown processor (JVM fallback)";
        }
        this.info = BackendSupport.info(BACKEND_ID, BACKEND_LABEL, model, cores, cores, total);
    }

    @Override
    public String id() {
        return BACKEND_ID;
    }

    @Override
    public String label() {
        return BACKEND_LABEL;
    }

    @Override
    public SystemInfo info() {
        return info;
    }

    @Override
    public BackendReading sample() {
        double usage = 0;
        double load = Double.NaN;
        if (osBean != null) {
            double v = osBean.getCpuLoad();
            if (v >= 0) {
                usage = Math.max(0, Math.min(100, v * 100.0));
            }
            load = osBean.getSystemLoadAverage();
        }
        CpuStats cpu = new CpuStats(usage, usage, 0, 0, 0, Math.max(0, 100 - usage),
                new double[]{usage}, Double.NaN, Double.NaN, Double.NaN, load, Double.NaN, Double.NaN, -1, -1);

        long totalMem = osBean != null ? osBean.getTotalMemorySize() : Runtime.getRuntime().maxMemory();
        long freeMem = osBean != null ? osBean.getFreeMemorySize() : Runtime.getRuntime().freeMemory();
        freeMem = Math.max(0, Math.min(totalMem, freeMem));
        long usedMem = Math.max(0, totalMem - freeMem);
        long swapTotal = 0;
        long swapFree = 0;
        if (osBean != null) {
            try {
                swapTotal = Math.max(0, osBean.getTotalSwapSpaceSize());
                swapFree = Math.max(0, Math.min(swapTotal, osBean.getFreeSwapSpaceSize()));
            } catch (Throwable ignored) {
            }
        }
        MemoryStats memory = new MemoryStats(totalMem, usedMem, freeMem, freeMem, 0, 0,
                swapTotal, Math.max(0, swapTotal - swapFree), swapFree);

        if (networkMap == null) {
            networkMap = NetworkSupport.snapshot();
        }
        Map<String, NetInterfaceStats> nets = new LinkedHashMap<>();
        for (NetworkSupport.AdapterInfo a : networkMap.values()) {
            if (a.loopback() || nets.containsKey(a.name())) {
                continue;
            }
            if (!a.up() && a.ipv4().isEmpty() && a.ipv6().isEmpty()) {
                continue;
            }
            nets.put(a.name(), new NetInterfaceStats(a.name(), a.displayName(), false, a.up(), a.mac(),
                    a.ipv4(), a.ipv6(), a.mtu(), a.speedMbps(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        }

        List<MountStats> mounts = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        File[] roots = File.listRoots();
        if (roots != null) {
            for (File f : roots) {
                long total = f.getTotalSpace();
                if (total <= 0 || !seen.add(f.getAbsolutePath())) {
                    continue;
                }
                long free = f.getFreeSpace();
                long usable = f.getUsableSpace();
                mounts.add(new MountStats(f.getAbsolutePath(), f.getAbsolutePath(), "filesystem",
                        total, Math.max(0, total - free), Math.max(0, usable), ""));
            }
        }
        StorageStats storage = new StorageStats(List.of(), mounts, 0, 0);
        long uptime = ManagementFactory.getRuntimeMXBean().getUptime() / 1000;
        return new BackendReading(uptime, cpu, memory, new ArrayList<>(nets.values()), storage);
    }
}
