package net.thevpc.nuts.ext.sysinfo.model;

import java.util.Locale;

/** Human readable formatting for monitor values. */
public final class Units {
    private static final String[] BYTE_UNITS = {"B", "KB", "MB", "GB", "TB", "PB"};
    private static final String[] RATE_UNITS = {"B/s", "KB/s", "MB/s", "GB/s", "TB/s"};
    private static final String DASH = "\u2014";

    private Units() {
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) {
            return DASH;
        }
        double v = bytes;
        int u = 0;
        while (v >= 1024 && u < BYTE_UNITS.length - 1) {
            v /= 1024.0;
            u++;
        }
        if (u == 0) {
            return bytes + " B";
        }
        return decimal(v) + " " + BYTE_UNITS[u];
    }

    /** Memory sizes with the conventional one decimal for GB/TB, integer for MB. */
    public static String formatMemory(long bytes) {
        if (bytes < 0) {
            return DASH;
        }
        double v = bytes;
        int u = 0;
        while (v >= 1024 && u < BYTE_UNITS.length - 1) {
            v /= 1024.0;
            u++;
        }
        if (u == 0) {
            return bytes + " B";
        }
        if (u == 1) {
            return String.format(Locale.ROOT, "%.0f %s", v, BYTE_UNITS[u]);
        }
        return String.format(Locale.ROOT, "%.1f %s", v, BYTE_UNITS[u]);
    }

    public static String formatRate(double bytesPerSecond) {
        if (Double.isNaN(bytesPerSecond) || bytesPerSecond < 0) {
            return DASH;
        }
        if (bytesPerSecond < 1024) {
            return String.format(Locale.ROOT, "%.0f B/s", bytesPerSecond);
        }
        double v = bytesPerSecond;
        int u = 0;
        while (v >= 1024 && u < RATE_UNITS.length - 1) {
            v /= 1024.0;
            u++;
        }
        return decimal(v) + " " + RATE_UNITS[u];
    }

    public static String formatRateCompact(double bytesPerSecond) {
        if (Double.isNaN(bytesPerSecond) || bytesPerSecond < 0) {
            return DASH;
        }
        if (bytesPerSecond < 1024) {
            return String.format(Locale.ROOT, "%.0f B/s", bytesPerSecond);
        }
        double v = bytesPerSecond;
        int u = 0;
        while (v >= 1024 && u < RATE_UNITS.length - 1) {
            v /= 1024.0;
            u++;
        }
        if (v >= 100) {
            return String.format(Locale.ROOT, "%.0f %s", v, RATE_UNITS[u]);
        }
        return String.format(Locale.ROOT, "%.1f %s", v, RATE_UNITS[u]);
    }

    public static String formatPercent(double percent) {
        if (Double.isNaN(percent)) {
            return DASH;
        }
        double p = clamp(percent, 0, 100);
        if (p >= 99.95) {
            return "100%";
        }
        return String.format(Locale.ROOT, "%.1f%%", p);
    }

    public static String formatPercentCompact(double percent) {
        if (Double.isNaN(percent)) {
            return DASH;
        }
        double p = clamp(percent, 0, 100);
        if (p >= 99.5) {
            return "100%";
        }
        return String.format(Locale.ROOT, "%.0f%%", p);
    }

    public static String formatFrequency(double mhz) {
        if (Double.isNaN(mhz) || mhz <= 0) {
            return DASH;
        }
        if (mhz >= 1000) {
            return String.format(Locale.ROOT, "%.2f GHz", mhz / 1000.0);
        }
        return String.format(Locale.ROOT, "%.0f MHz", mhz);
    }

    public static String formatTemperature(double celsius) {
        if (Double.isNaN(celsius) || celsius <= 0) {
            return DASH;
        }
        return String.format(Locale.ROOT, "%.0f \u00b0C", celsius);
    }

    public static String formatPower(double watts) {
        if (Double.isNaN(watts) || watts < 0) {
            return DASH;
        }
        if (watts >= 100) {
            return String.format(Locale.ROOT, "%.0f W", watts);
        }
        return String.format(Locale.ROOT, "%.1f W", watts);
    }

    public static String formatLoad(double load) {
        if (Double.isNaN(load) || load < 0) {
            return DASH;
        }
        return String.format(Locale.ROOT, "%.2f", load);
    }

    public static String formatUptime(long seconds) {
        if (seconds < 0) {
            return DASH;
        }
        long d = seconds / 86400;
        long h = (seconds % 86400) / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        if (d > 0) {
            return d + "d " + h + "h " + m + "m";
        }
        if (h > 0) {
            return h + "h " + m + "m";
        }
        if (m > 0) {
            return m + "m " + s + "s";
        }
        return s + "s";
    }

    public static String formatRelativeTime(long millis) {
        long abs = Math.abs(millis);
        if (abs < 1500) {
            return "now";
        }
        long s = Math.round(abs / 1000.0);
        if (s < 60) {
            return "-" + s + "s";
        }
        long m = s / 60;
        long rem = s % 60;
        if (m < 60) {
            return rem == 0 ? "-" + m + "m" : "-" + m + "m" + String.format(Locale.ROOT, "%02ds", rem);
        }
        long h = m / 60;
        return "-" + h + "h" + (m % 60) + "m";
    }

    public static String formatCpuTime(long millis) {
        if (millis <= 0) {
            return "0s";
        }
        if (millis < 60_000) {
            double sec = millis / 1000.0;
            return sec >= 10 ? String.format(Locale.ROOT, "%.0fs", sec) : String.format(Locale.ROOT, "%.1fs", sec);
        }
        long totalSec = millis / 1000;
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        if (h > 0) {
            return h + "h " + String.format(Locale.ROOT, "%02dm", m);
        }
        return m + "m " + String.format(Locale.ROOT, "%02ds", s);
    }

    public static String formatDateTime(long epochMillis) {
        if (epochMillis <= 0) {
            return DASH;
        }
        return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(java.time.ZoneId.systemDefault())
                .format(java.time.Instant.ofEpochMilli(epochMillis));
    }

    public static String formatInterval(long millis) {
        if (millis % 1000 == 0) {
            return (millis / 1000) + "s";
        }
        return String.format(Locale.ROOT, "%.1fs", millis / 1000.0);
    }

    /** A human friendly rounded upper bound for auto-scaled charts. */
    public static double niceCeiling(double value, double minimum) {
        if (Double.isNaN(value) || value <= 0) {
            return minimum;
        }
        double target = Math.max(value * 1.12, minimum);
        double exp = Math.floor(Math.log10(target));
        double base = Math.pow(10, exp);
        double n = target / base;
        double step;
        if (n <= 1) {
            step = 1;
        } else if (n <= 2) {
            step = 2;
        } else if (n <= 2.5) {
            step = 2.5;
        } else if (n <= 5) {
            step = 5;
        } else {
            step = 10;
        }
        return step * base;
    }


    /**
     * Binary-friendly upper bound for byte-rate charts: the axis maximum is a
     * power-of-two multiple of a 1024-based unit so quarter grid labels stay
     * clean (for example 2.0 KB/s -> 1.5 KB/s -> 1.0 KB/s -> 512 B/s).
     */
    public static double niceRateCeiling(double value, double minimum) {
        if (Double.isNaN(value) || value <= 0) {
            return minimum;
        }
        double target = Math.max(value * 1.12, minimum);
        double exp = Math.floor(Math.log(target) / Math.log(1024.0));
        if (exp < 0) {
            exp = 0;
        }
        double base = Math.pow(1024.0, exp);
        double n = target / base;
        double step = 1;
        while (step < n && step < 1024) {
            step *= 2;
        }
        return step * base;
    }

    public static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public static String escapeHtml(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String decimal(double v) {
        if (v >= 100) {
            return String.format(Locale.ROOT, "%.0f", v);
        }
        if (v >= 10) {
            return String.format(Locale.ROOT, "%.1f", v);
        }
        return String.format(Locale.ROOT, "%.2f", v);
    }

    /** Formats a normalized CPU percentage (all cores = 100%) in both common views. */
    public static String formatCpuShare(double percentOfAllCores, int logicalCores) {
        int cores = Math.max(1, logicalCores);
        double pct = clamp(percentOfAllCores, 0, 100);
        double oneCore = pct * cores / 100.0;
        return String.format(java.util.Locale.ROOT, "%.1f%% of all cores (%.2f core%s of %d)",
                pct, oneCore, oneCore == 1.0 ? "" : "s", cores);
    }

    /** Human explanation of CPU normalization used throughout nmon. */
    public static String cpuScaleExplanation(int logicalCores) {
        int cores = Math.max(1, logicalCores);
        if (cores == 1) {
            return "1 logical CPU: 100% = the whole machine";
        }
        return String.format(java.util.Locale.ROOT,
                "%d logical CPUs: one fully busy thread = 100%% of one core = %.1f%% of all cores; 100%% in charts = all cores busy",
                cores, 100.0 / cores);
    }
}
