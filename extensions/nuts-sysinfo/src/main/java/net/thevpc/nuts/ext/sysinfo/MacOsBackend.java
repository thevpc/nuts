package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.CpuStats;
import net.thevpc.nuts.ext.sysinfo.model.MemoryStats;
import net.thevpc.nuts.ext.sysinfo.model.NetInterfaceStats;
import net.thevpc.nuts.ext.sysinfo.model.StorageStats;
import net.thevpc.nuts.ext.sysinfo.model.SystemInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * macOS backend using the BSD userland that ships with every Mac. The collector
 * runs one {@code /bin/sh} script: {@code top -l 2} gives a real CPU delta,
 * {@code vm_stat} memory composition, {@code netstat -ibn} interface counters,
 * {@code df -kP} capacities and {@code sysctl} swap/uptime/frequency. Disk
 * activity counters are not exposed by macOS without a native helper, so only
 * capacity is shown there.
 */
public final class MacOsBackend implements MonitorBackend {
    private static final String ID = "macos-bsd";
    private static final String LABEL = "macOS BSD userland";
    private static final String SCRIPT = """
            export LC_ALL=C
            echo '@@TOP'
            top -l 2 -s 1 -n 0 | grep -E 'CPU usage:|PhysMem:|Load Avg:'
            echo '@@VM'
            vm_stat
            echo '@@SWAP'
            sysctl -n vm.swapusage
            echo '@@UPTIME'
            sysctl -n kern.boottime
            echo '@@NET'
            netstat -ibn
            echo '@@DF'
            df -kP
            echo '@@FREQ'
            sysctl -n hw.cpufrequency hw.cpufrequency_max
            """;

    private final SystemInfo info;
    private final int cores;
    private final long totalMemory;
    private final long timeoutMillis;
    private Map<String, long[]> prevNet;
    private long prevNanos;

    public MacOsBackend(int cores, long totalMemory) {
        this.cores = Math.max(1, cores);
        this.totalMemory = totalMemory;
        this.timeoutMillis = 6000;
        this.info = BackendSupport.info(ID, LABEL, "Apple processor", this.cores, this.cores, totalMemory);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String label() {
        return LABEL;
    }

    @Override
    public SystemInfo info() {
        return info;
    }

    @Override
    public void reset() {
        prevNet = null;
        prevNanos = 0;
    }

    @Override
    public BackendReading sample() {
        String out = CommandRunner.runForOutput(timeoutMillis, "/bin/sh", "-c", SCRIPT);
        long now = System.currentTimeMillis();
        long nano = System.nanoTime();
        MacOsProtocol.Reading r = MacOsProtocol.parse(out, totalMemory, now);
        double elapsed = prevNanos == 0 ? 0 : (nano - prevNanos) / 1_000_000_000.0;
        prevNanos = nano;

        CpuStats cpu = new CpuStats(r.cpuPercent(), r.userPercent(), r.systemPercent(), 0, 0, r.idlePercent(),
                new double[]{r.cpuPercent()}, r.freqMhz(), r.maxFreqMhz(), Double.NaN,
                r.load1(), r.load5(), r.load15(), -1, -1);
        MemoryStats memory = new MemoryStats(r.memTotal(), r.memUsed(), r.memAvailable(), r.memFree(),
                r.memCached(), 0, r.swapTotal(), r.swapUsed(), r.swapFree());

        Map<String, NetworkSupport.AdapterInfo> adapters = NetworkSupport.snapshot();
        Map<String, long[]> next = new LinkedHashMap<>();
        List<NetInterfaceStats> networks = new ArrayList<>();
        for (MacOsProtocol.NetRaw n : r.networks()) {
            next.put(n.name(), new long[]{n.rxBytes(), n.txBytes()});
            double rxRate = 0, txRate = 0;
            if (prevNet != null && elapsed > 0) {
                long[] p = prevNet.get(n.name());
                if (p != null) {
                    rxRate = Math.max(0, n.rxBytes() - p[0]) / elapsed;
                    txRate = Math.max(0, n.txBytes() - p[1]) / elapsed;
                }
            }
            NetworkSupport.AdapterInfo a = NetworkSupport.find(adapters, n.name());
            String mac = n.mac().isBlank() ? a.mac() : n.mac();
            networks.add(new NetInterfaceStats(n.name(), a.displayName(), false, a.up(), mac, a.ipv4(), a.ipv6(),
                    a.mtu(), a.speedMbps(), n.rxBytes(), n.txBytes(), rxRate, txRate, n.rxPackets(), n.txPackets(),
                    n.rxErrors(), n.txErrors(), 0, 0));
        }
        prevNet = next;

        StorageStats storage = new StorageStats(List.of(), r.mounts(), 0, 0);
        return new BackendReading((long) Math.round(r.uptimeSeconds()), cpu, memory, networks, storage);
    }
}
