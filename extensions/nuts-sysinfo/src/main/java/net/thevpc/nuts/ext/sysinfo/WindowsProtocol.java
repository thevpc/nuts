package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.BlockDeviceStats;
import net.thevpc.nuts.ext.sysinfo.model.MountStats;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parser for the small line protocol emitted by the Windows PowerShell
 * collector. Keeping the protocol line-based avoids a JSON dependency and
 * makes the collector testable with captured output.
 */
public final class WindowsProtocol {
    private WindowsProtocol() {
    }

    public record NetRaw(String name, String displayName, long rxBytes, long txBytes, long rxPackets, long txPackets,
                         long rxErrors, long txErrors, long rxDropped, long txDropped, String mac, String ipv4,
                         String ipv6, long speedMbps, boolean up) {
    }

    public record Reading(long uptimeSeconds, double totalCpuPercent, double userPercent, double systemPercent,
                          double idlePercent, double[] corePercents, double frequencyMhz, double maxFrequencyMhz,
                          double temperatureCelsius, long memTotal, long memAvailable, long memFree,
                          long swapTotal, long swapUsed, List<NetRaw> networks, List<BlockDeviceStats> disks,
                          List<MountStats> mounts) {
        public Reading {
            corePercents = corePercents == null ? new double[0] : corePercents;
            networks = networks == null ? List.of() : List.copyOf(networks);
            disks = disks == null ? List.of() : List.copyOf(disks);
            mounts = mounts == null ? List.of() : List.copyOf(mounts);
        }
    }

    public static Reading parse(String output) {
        long uptime = 0;
        double totalCpu = 0, user = 0, sys = 0, idle = 100;
        Map<Integer, double[]> cores = new LinkedHashMap<>();
        double[] totalCpuLine = null;
        double freq = Double.NaN, maxFreq = Double.NaN, temp = Double.NaN;
        long memTotal = 0, memAvail = 0, memFree = 0, swapTotal = 64L * 1024 * 1024 * 1024, swapUsed = 0;
        boolean sawMem = false;
        List<NetRaw> nets = new ArrayList<>();
        List<BlockDeviceStats> disks = new ArrayList<>();
        List<MountStats> mounts = new ArrayList<>();

        if (output != null) {
            for (String line : output.split("\\R")) {
                if (line.isBlank()) {
                    continue;
                }
                String[] p = line.split(";", -1);
                if (p.length < 2) {
                    continue;
                }
                switch (p[0].trim()) {
                    case "UPTIME" -> uptime = parseLong(p[1], 0);
                    case "CPU" -> {
                        if (p.length < 6) {
                            continue;
                        }
                        String name = p[1].trim();
                        double[] vals = {num(p[2]), num(p[3]), num(p[4]), num(p[5])};
                        if (name.equalsIgnoreCase("_Total")) {
                            totalCpuLine = vals;
                        } else if (name.matches("\\d+")) {
                            cores.put(Integer.parseInt(name), vals);
                        }
                    }
                    case "FREQ" -> {
                        if (p.length >= 3) {
                            freq = num(p[1]);
                            maxFreq = num(p[2]);
                        }
                    }
                    case "TEMP" -> {
                        if (p.length >= 2) {
                            temp = num(p[1]);
                        }
                    }
                    case "MEM" -> {
                        if (p.length >= 6) {
                            memTotal = parseLong(p[1], 0);
                            memAvail = parseLong(p[2], 0);
                            memFree = parseLong(p[3], 0);
                            swapTotal = parseLong(p[4], 0);
                            swapUsed = parseLong(p[5], 0);
                            sawMem = true;
                        }
                    }
                    case "NET" -> {
                        if (p.length >= 16) {
                            nets.add(new NetRaw(p[1], p[15], parseLong(p[2], 0), parseLong(p[3], 0),
                                    parseLong(p[4], 0), parseLong(p[5], 0), parseLong(p[6], 0), parseLong(p[7], 0),
                                    parseLong(p[8], 0), parseLong(p[9], 0), p[10], p[11], p[12], parseLong(p[13], 0),
                                    parseLong(p[14], 1) != 0));
                        }
                    }
                    case "DIO" -> {
                        if (p.length >= 7 && !p[1].trim().equalsIgnoreCase("_Total")) {
                            String name = stripDiskOrdinal(p[1]);
                            double read = Math.max(0, num(p[2]));
                            double write = Math.max(0, num(p[3]));
                            double util = Math.max(0, Math.min(100, num(p[4])));
                            disks.add(new BlockDeviceStats(name, read, write, util, Math.max(0, num(p[5])),
                                    Math.max(0, num(p[6])), 0, 0));
                        }
                    }
                    case "MNT" -> {
                        if (p.length >= 6) {
                            long total = parseLong(p[4], 0);
                            long free = parseLong(p[5], 0);
                            if (total > 0) {
                                String mount = p[1];
                                String device = p[2];
                                String fs = p[3];
                                String block = "";
                                for (BlockDeviceStats d : disks) {
                                    if (d.name().contains(device) || device.contains(d.name())) {
                                        block = d.name();
                                        break;
                                    }
                                }
                                mounts.add(new MountStats(mount, device, fs, total, Math.max(0, total - free),
                                        Math.max(0, free), block));
                            }
                        }
                    }
                    default -> {
                    }
                }
            }
        }
        double[] core = new double[cores.size()];
        int ci = 0;
        for (Map.Entry<Integer, double[]> e : cores.entrySet()) {
            core[ci++] = clamp(e.getValue()[0]);
        }
        if (totalCpuLine != null) {
            totalCpu = clamp(totalCpuLine[0]);
            user = clamp(totalCpuLine[1]);
            sys = clamp(totalCpuLine[2]);
            idle = clamp(totalCpuLine[3]);
        } else if (!cores.isEmpty()) {
            double u = 0, s = 0, i = 0;
            for (double[] v : cores.values()) {
                u += v[1];
                s += v[2];
                i += v[3];
            }
            u /= cores.size();
            s /= cores.size();
            i /= cores.size();
            user = clamp(u);
            sys = clamp(s);
            idle = clamp(i);
            totalCpu = clamp(100 - idle);
        }
        if (!sawMem) {
            memTotal = 0;
        }
        return new Reading(uptime, totalCpu, user, sys, idle, core, freq, maxFreq, temp,
                memTotal, memAvail, memFree, swapTotal, swapUsed, nets, disks, mounts);
    }

    private static String stripDiskOrdinal(String raw) {
        String s = raw == null ? "" : raw.trim();
        // Win32_PerfFormattedData_PerfDisk_PhysicalDisk names look like "0 C:" or "1 D: E:"
        int sp = s.indexOf(' ');
        if (sp > 0 && s.substring(0, sp).matches("\\d+")) {
            s = s.substring(sp + 1).trim();
        }
        return s.isEmpty() ? raw : s;
    }

    private static double clamp(double v) {
        if (Double.isNaN(v)) {
            return 0;
        }
        return Math.max(0, Math.min(100, v));
    }

    private static double num(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static long parseLong(String s, long fallback) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
