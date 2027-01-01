package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.MountStats;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses the tagged output of the macOS shell collector (top, vm_stat, netstat, df, sysctl). */
public final class MacOsProtocol {
    private static final Pattern CPU = Pattern.compile(
            "CPU usage:\\s*([\\d.]+)%\\s*user,\\s*([\\d.]+)%\\s*sys,\\s*([\\d.]+)%\\s*idle");
    private static final Pattern LOAD = Pattern.compile("Load Avg:\\s*([\\d.]+),\\s*([\\d.]+),\\s*([\\d.]+)");
    private static final Pattern PHYSMEM = Pattern.compile("PhysMem:\\s*([\\d.]+)([KMGTP]?)");
    private static final Pattern PAGE_SIZE = Pattern.compile("page size of (\\d+) bytes");
    private static final Pattern SWAP = Pattern.compile("total\\s*=\\s*([\\d.]+)([KMGTP]?)\\s+used\\s*=\\s*([\\d.]+)([KMGTP]?)");
    private static final Pattern BOOT_SEC = Pattern.compile("sec\\s*=\\s*(\\d+)");

    private MacOsProtocol() {
    }

    public record NetRaw(String name, long rxBytes, long txBytes, long rxPackets, long txPackets,
                         long rxErrors, long txErrors, String mac) {
    }

    public record Reading(double uptimeSeconds, double cpuPercent, double userPercent, double systemPercent,
                          double idlePercent, double load1, double load5, double load15, double freqMhz,
                          double maxFreqMhz, long memTotal, long memUsed, long memAvailable, long memFree,
                          long memCached, long memWired, long swapTotal, long swapUsed, long swapFree,
                          List<NetRaw> networks, List<MountStats> mounts) {
        public Reading {
            networks = networks == null ? List.of() : List.copyOf(networks);
            mounts = mounts == null ? List.of() : List.copyOf(mounts);
        }
    }

    public static Reading parse(String output, long totalMemoryBytes, long nowMillis) {
        if (output == null) {
            output = "";
        }
        Map<String, String> sections = new LinkedHashMap<>();
        String current = "";
        for (String line : output.split("\\R")) {
            if (line.startsWith("@@")) {
                current = line.substring(2).trim();
                sections.put(current, "");
            } else if (!current.isEmpty()) {
                sections.merge(current, line + "\n", String::concat);
            }
        }
        String top = sections.getOrDefault("TOP", "");
        double cpu = 0, user = 0, sys = 0, idle = 100, l1 = Double.NaN, l5 = Double.NaN, l15 = Double.NaN;
        Matcher m = CPU.matcher(top);
        boolean cpuFound = false;
        while (m.find()) {
            user = parse(m.group(1));
            sys = parse(m.group(2));
            idle = parse(m.group(3));
            cpu = Math.max(0, Math.min(100, 100 - idle));
            cpuFound = true;
        }
        if (!cpuFound) {
            idle = 100;
        }
        Matcher lm = LOAD.matcher(top);
        while (lm.find()) {
            l1 = parse(lm.group(1));
            l5 = parse(lm.group(2));
            l15 = parse(lm.group(3));
        }
        // vm_stat ---------------------------------------------------------------
        String vm = sections.getOrDefault("VM", "");
        long pageSize = 4096;
        Matcher pm = PAGE_SIZE.matcher(vm);
        if (pm.find()) {
            pageSize = (long) parse(pm.group(1));
        }
        long pagesFree = pages(vm, "Pages free");
        long pagesActive = pages(vm, "Pages active");
        long pagesInactive = pages(vm, "Pages inactive");
        long pagesSpeculative = pages(vm, "Pages speculative");
        long pagesWired = pages(vm, "Pages wired down");
        long pagesCompressor = pages(vm, "Pages occupied by compressor");
        long pagesFileBacked = pages(vm, "File-backed pages");
        long pagesPurgeable = pages(vm, "Pages purgeable");
        long memTotal = totalMemoryBytes > 0 ? totalMemoryBytes : parseSizeMatched(PHYSMEM, top, 0);
        long memFree = (pagesFree + pagesSpeculative) * pageSize;
        long available = (pagesFree + pagesSpeculative + pagesInactive + pagesPurgeable) * pageSize;
        if (memTotal <= 0) {
            memTotal = (pagesActive + pagesInactive + pagesSpeculative + pagesFree + pagesWired + pagesCompressor) * pageSize;
        }
        available = Math.max(0, Math.min(memTotal, available));
        long used = Math.max(0, memTotal - available);
        long cached = Math.max(0, Math.min(used, pagesFileBacked * pageSize));
        long wired = Math.max(0, pagesWired * pageSize);

        // swap ------------------------------------------------------------------
        String swapText = sections.getOrDefault("SWAP", "");
        long swapTotal = 0, swapUsed = 0, swapFree = 0;
        Matcher sm = SWAP.matcher(swapText);
        if (sm.find()) {
            swapTotal = (long) (parse(sm.group(1)) * multiplier(sm.group(2)));
            swapUsed = (long) (parse(sm.group(3)) * multiplier(sm.group(4)));
            swapFree = Math.max(0, swapTotal - swapUsed);
        }

        // uptime ----------------------------------------------------------------
        double uptime = 0;
        Matcher bm = BOOT_SEC.matcher(sections.getOrDefault("UPTIME", ""));
        if (bm.find()) {
            long boot = (long) parse(bm.group(1));
            uptime = Math.max(0, nowMillis / 1000.0 - boot);
        }

        // frequency -------------------------------------------------------------
        double freq = Double.NaN, maxFreq = Double.NaN;
        String[] fl = sections.getOrDefault("FREQ", "").trim().split("\\s+");
        if (fl.length >= 1) {
            double hz = parseOrNaN(fl[0]);
            if (!Double.isNaN(hz) && hz > 0) {
                freq = hz / 1e6;
            }
        }
        if (fl.length >= 2) {
            double hz = parseOrNaN(fl[1]);
            if (!Double.isNaN(hz) && hz > 0) {
                maxFreq = hz / 1e6;
            }
        }

        // network ---------------------------------------------------------------
        Map<String, NetRaw> netMap = new LinkedHashMap<>();
        Map<String, String> macs = new LinkedHashMap<>();
        for (String line : sections.getOrDefault("NET", "").split("\\R")) {
            String[] p = line.trim().split("\\s+");
            if (p.length < 10 || p[0].equals("Name")) {
                continue;
            }
            String name = p[0];
            if (name.startsWith("lo") || name.contains("Loopback")) {
                continue;
            }
            if (p[2].startsWith("<Link#")) {
                if (p.length > 3 && p[3].matches("([0-9a-fA-F]{1,2}:){5}[0-9a-fA-F]{1,2}")) {
                    macs.put(name, p[3].toUpperCase(Locale.ROOT));
                }
            }
            if (!netMap.containsKey(name) && isLong(p[4]) && isLong(p[6]) && isLong(p[7]) && isLong(p[9])) {
                netMap.put(name, new NetRaw(name, parseLong(p[6]), parseLong(p[9]), parseLong(p[4]),
                        parseLong(p[7]), parseLongOr(p[5], 0), parseLongOr(p[8], 0), ""));
            }
        }
        List<NetRaw> networks = new ArrayList<>();
        for (NetRaw n : netMap.values()) {
            networks.add(new NetRaw(n.name(), n.rxBytes(), n.txBytes(), n.rxPackets(), n.txPackets(),
                    n.rxErrors(), n.txErrors(), macs.getOrDefault(n.name(), "")));
        }

        // mounts ----------------------------------------------------------------
        List<MountStats> mounts = new ArrayList<>();
        String[] dl = sections.getOrDefault("DF", "").split("\\R");
        for (String line : dl) {
            if (line.isBlank() || line.startsWith("Filesystem")) {
                continue;
            }
            String[] p = line.trim().split("\\s+", 6);
            if (p.length < 6 || !p[0].startsWith("/dev/")) {
                continue;
            }
            long blocks = parseLongOr(p[1], -1);
            long usedK = parseLongOr(p[2], -1);
            long availK = parseLongOr(p[3], -1);
            if (blocks < 0 || usedK < 0 || availK < 0) {
                continue;
            }
            mounts.add(new MountStats(p[5], p[0], guessFs(p[0]), blocks * 1024L, usedK * 1024L,
                    availK * 1024L, blockName(p[0])));
        }
        return new Reading(uptime, cpu, user, sys, idle, l1, l5, l15, freq, maxFreq,
                memTotal, used, available, memFree, cached, wired, swapTotal, swapUsed, swapFree, networks, mounts);
    }

    private static String guessFs(String device) {
        if (device.startsWith("/dev/disk")) {
            return "apfs";
        }
        return "filesystem";
    }

    private static String blockName(String device) {
        int slash = device.lastIndexOf('/');
        return slash >= 0 ? device.substring(slash + 1) : device;
    }

    private static long pages(String vm, String key) {
        for (String line : vm.split("\\R")) {
            if (line.startsWith(key + ":")) {
                String rest = line.substring(key.length() + 1).trim();
                String digits = rest.split("\\s+")[0].replaceAll("[^0-9]", "");
                try {
                    return digits.isEmpty() ? 0 : Long.parseLong(digits);
                } catch (NumberFormatException e) {
                    return 0;
                }
            }
        }
        return 0;
    }

    private static long parseSizeMatched(Pattern p, String text, long fallback) {
        Matcher m = p.matcher(text);
        long v = fallback;
        while (m.find()) {
            v = (long) (parse(m.group(1)) * multiplier(m.group(2)));
        }
        return v;
    }

    private static double multiplier(String unit) {
        if (unit == null || unit.isEmpty()) {
            return 1;
        }
        return switch (unit.toUpperCase(Locale.ROOT)) {
            case "K" -> 1024.0;
            case "M" -> 1024.0 * 1024.0;
            case "G" -> 1024.0 * 1024.0 * 1024.0;
            case "T" -> 1024.0 * 1024.0 * 1024.0 * 1024.0;
            case "P" -> 1024.0 * 1024.0 * 1024.0 * 1024.0 * 1024.0;
            default -> 1;
        };
    }

    private static boolean isLong(String s) {
        try {
            Long.parseLong(s);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static long parseLongOr(String s, long fallback) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static double parse(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static double parseOrNaN(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return Double.NaN;
        }
    }
}
