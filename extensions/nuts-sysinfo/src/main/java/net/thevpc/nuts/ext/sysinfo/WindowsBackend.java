package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.BlockDeviceStats;
import net.thevpc.nuts.ext.sysinfo.model.CpuStats;
import net.thevpc.nuts.ext.sysinfo.model.MemoryStats;
import net.thevpc.nuts.ext.sysinfo.model.MountStats;
import net.thevpc.nuts.ext.sysinfo.model.NetInterfaceStats;
import net.thevpc.nuts.ext.sysinfo.model.StorageStats;
import net.thevpc.nuts.ext.sysinfo.model.SystemInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Windows backend. A single PowerShell/CIM script gathers CPU, memory, network,
 * disk and logical-volume counters in one shot (CIM classes are
 * language-neutral, unlike localized performance counter paths). The first
 * sample only establishes network baselines.
 */
public final class WindowsBackend implements MonitorBackend {
    private static final String ID = "windows-cim";
    private static final String LABEL = "Windows PowerShell CIM";
    private static final String SCRIPT = """
            $ErrorActionPreference = 'SilentlyContinue'
            [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
            $os = Get-CimInstance Win32_OperatingSystem
            if ($os) {
              $up = [int64]((Get-Date) - $os.LastBootUpTime).TotalSeconds
              'UPTIME;' + $up
              $totalMem = [int64]$os.TotalVisibleMemorySize * 1024
              $freeMem = [int64]$os.FreePhysicalMemory * 1024
              $swapTotal = ([int64]$os.TotalVirtualMemorySize - [int64]$os.TotalVisibleMemorySize) * 1024
              $swapFree = ([int64]$os.FreeVirtualMemory - [int64]$os.FreePhysicalMemory) * 1024
              if ($swapTotal -lt 0) { $swapTotal = 0 }
              if ($swapFree -lt 0) { $swapFree = 0 }
              if ($swapFree -gt $swapTotal) { $swapFree = $swapTotal }
              $mp = Get-CimInstance Win32_PerfFormattedData_PerfOS_Memory
              $avail = $freeMem
              if ($mp -and $mp.AvailableMBytes -gt 0) { $avail = [int64]$mp.AvailableMBytes * 1MB }
              'MEM;' + $totalMem + ';' + $avail + ';' + $freeMem + ';' + $swapTotal + ';' + ($swapTotal - $swapFree)
            }
            $cpu = Get-CimInstance Win32_PerfFormattedData_PerfOS_Processor
            if ($cpu) {
              foreach ($p in $cpu) {
                'CPU;' + $p.Name + ';' + $p.PercentProcessorTime + ';' + $p.PercentUserTime + ';' + $p.PercentPrivilegedTime + ';' + $p.PercentIdleTime
              }
            }
            $procs = Get-CimInstance Win32_Processor
            if ($procs) {
              $cur = ($procs | Measure-Object -Property CurrentClockSpeed -Average).Average
              $mx = ($procs | Measure-Object -Property MaxClockSpeed -Maximum).Maximum
              'FREQ;' + $cur + ';' + $mx
            }
            $tz = Get-CimInstance -Namespace root/WMI -ClassName MSAcpi_ThermalZoneTemperature -ErrorAction SilentlyContinue | Select-Object -First 1
            if ($tz -and $tz.CurrentTemperature) {
              'TEMP;' + [math]::Round(($tz.CurrentTemperature / 10.0) - 273.15, 1)
            }
            $adapters = Get-NetAdapter -ErrorAction SilentlyContinue
            if ($adapters) {
              foreach ($a in $adapters) {
                if ($a.Status -ne 'Up') { continue }
                $st = Get-NetAdapterStatistics -Name $a.Name -ErrorAction SilentlyContinue
                if (-not $st) { continue }
                $ip = (Get-NetIPAddress -InterfaceIndex $a.ifIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue | Select-Object -First 1).IPAddress
                $ip6 = (Get-NetIPAddress -InterfaceIndex $a.ifIndex -AddressFamily IPv6 -ErrorAction SilentlyContinue | Select-Object -First 1).IPAddress
                $speed = 0
                'NET;' + $a.Name + ';' + $st.ReceivedBytes + ';' + $st.SentBytes + ';' + $st.ReceivedUnicastPackets + ';' + $st.SentUnicastPackets + ';' + $st.ReceivedPacketErrors + ';' + $st.OutboundPacketErrors + ';' + $st.ReceivedDiscardedPackets + ';' + $st.OutboundDiscardedPackets + ';' + $a.MacAddress + ';' + $ip + ';' + $ip6 + ';' + $speed + ';1;' + $a.InterfaceDescription
              }
            }
            $pd = Get-CimInstance Win32_PerfFormattedData_PerfDisk_PhysicalDisk
            if ($pd) {
              foreach ($d in $pd) {
                if ($d.Name -eq '_Total') { continue }
                'DIO;' + $d.Name + ';' + $d.DiskReadBytesPersec + ';' + $d.DiskWriteBytesPersec + ';' + $d.PercentDiskTime + ';' + $d.DiskReadsPersec + ';' + $d.DiskWritesPersec
              }
            }
            $vols = Get-CimInstance Win32_LogicalDisk -Filter 'DriveType=3'
            if ($vols) {
              foreach ($v in $vols) {
                'MNT;' + $v.DeviceID + ';' + $v.DeviceID + ';' + $v.FileSystem + ';' + $v.Size + ';' + $v.FreeSpace
              }
            }
            """;

    private final String executable;
    private final SystemInfo info;
    private final long timeoutMillis;
    private final int cores;
    private Map<String, long[]> prevNet;
    private long prevNanos;

    public WindowsBackend(String executable, long timeoutMillis, int cores) {
        this.executable = executable;
        this.timeoutMillis = timeoutMillis;
        this.cores = Math.max(1, cores);
        long total = SysEnv.totalMemoryFromNuts();
        String model = System.getenv("PROCESSOR_IDENTIFIER");
        if (model == null || model.isBlank()) {
            model = "Windows processor";
        }
        this.info = BackendSupport.info(ID, LABEL, model, this.cores, this.cores, total);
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
        String out = CommandRunner.runForOutput(timeoutMillis, executable,
                "-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", SCRIPT);
        WindowsProtocol.Reading r = WindowsProtocol.parse(out);
        long now = System.nanoTime();
        double elapsedSec = prevNanos == 0 ? 0 : (now - prevNanos) / 1_000_000_000.0;
        prevNanos = now;
        // Windows reports cumulative NIC counters; derive rates from the previous sample.
        List<NetInterfaceStats> nets = new ArrayList<>();
        Map<String, long[]> next = new LinkedHashMap<>();
        for (WindowsProtocol.NetRaw raw : r.networks()) {
            String key = raw.name();
            next.put(key, new long[]{raw.rxBytes(), raw.txBytes()});
            double rx = 0, tx = 0;
            if (prevNet != null && elapsedSec > 0) {
                long[] p = prevNet.get(key);
                if (p != null) {
                    long dRx = Math.max(0, raw.rxBytes() - p[0]);
                    long dTx = Math.max(0, raw.txBytes() - p[1]);
                    rx = dRx / elapsedSec;
                    tx = dTx / elapsedSec;
                }
            }
            String name = raw.name();
            boolean loopback = name != null && (name.toLowerCase(Locale.ROOT).contains("loopback"));
            if (loopback) {
                continue;
            }
            nets.add(new NetInterfaceStats(name, raw.displayName(), false, raw.up(), raw.mac(), raw.ipv4(), raw.ipv6(),
                    0, raw.speedMbps(), raw.rxBytes(), raw.txBytes(), rx, tx, raw.rxPackets(), raw.txPackets(),
                    raw.rxErrors(), raw.txErrors(), raw.rxDropped(), raw.txDropped()));
        }
        prevNet = next;

        double util = Math.max(0, Math.min(100, r.totalCpuPercent()));
        CpuStats cpu = new CpuStats(util, r.userPercent(), r.systemPercent(), 0, 0, r.idlePercent(),
                r.corePercents(), r.frequencyMhz(), r.maxFrequencyMhz(), r.temperatureCelsius(),
                Double.NaN, Double.NaN, Double.NaN, -1, -1);

        long totalMem = r.memTotal();
        long avail = Math.max(0, Math.min(totalMem, r.memAvailable()));
        long free = Math.max(0, Math.min(totalMem, r.memFree()));
        long swapTotal = Math.max(0, r.swapTotal());
        long swapUsed = Math.max(0, Math.min(swapTotal, r.swapUsed()));
        MemoryStats mem = new MemoryStats(totalMem, Math.max(0, totalMem - avail), avail, free, 0, 0,
                swapTotal, swapUsed, Math.max(0, swapTotal - swapUsed));

        List<BlockDeviceStats> disks = r.disks();
        double tr = 0, tw = 0;
        for (BlockDeviceStats d : disks) {
            tr += d.readBytesPerSec();
            tw += d.writeBytesPerSec();
        }
        StorageStats storage = new StorageStats(disks, r.mounts(), tr, tw);
        return new BackendReading(r.uptimeSeconds(), cpu, mem, nets, storage);
    }
}
