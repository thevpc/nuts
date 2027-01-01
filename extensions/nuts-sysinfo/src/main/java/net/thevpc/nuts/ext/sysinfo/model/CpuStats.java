package net.thevpc.nuts.ext.sysinfo.model;

import java.util.Arrays;

/** One CPU reading. Percentages are in the 0..100 range. */
public record CpuStats(
        double usagePercent,
        double userPercent,
        double systemPercent,
        double iowaitPercent,
        double stealPercent,
        double idlePercent,
        double[] coreUsagePercent,
        double frequencyMhz,
        double maxFrequencyMhz,
        double temperatureCelsius,
        double load1,
        double load5,
        double load15,
        long processes,
        long runningProcesses) {

    public CpuStats {
        coreUsagePercent = coreUsagePercent == null ? new double[0] : coreUsagePercent.clone();
    }

    @Override
    public double[] coreUsagePercent() {
        return coreUsagePercent.clone();
    }

    public int coreCount() {
        return coreUsagePercent.length;
    }

    public static CpuStats empty(int cores) {
        return new CpuStats(0, 0, 0, 0, 0, 100, new double[Math.max(0, cores)],
                0, 0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, -1, -1);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CpuStats that)) {
            return false;
        }
        return Double.compare(usagePercent, that.usagePercent) == 0
                && Double.compare(userPercent, that.userPercent) == 0
                && Double.compare(systemPercent, that.systemPercent) == 0
                && Double.compare(iowaitPercent, that.iowaitPercent) == 0
                && Double.compare(stealPercent, that.stealPercent) == 0
                && Double.compare(idlePercent, that.idlePercent) == 0
                && Arrays.equals(coreUsagePercent, that.coreUsagePercent)
                && Double.compare(frequencyMhz, that.frequencyMhz) == 0
                && Double.compare(maxFrequencyMhz, that.maxFrequencyMhz) == 0
                && Double.compare(temperatureCelsius, that.temperatureCelsius) == 0
                && Double.compare(load1, that.load1) == 0
                && Double.compare(load5, that.load5) == 0
                && Double.compare(load15, that.load15) == 0
                && processes == that.processes && runningProcesses == that.runningProcesses;
    }

    @Override
    public int hashCode() {
        int r = Double.hashCode(usagePercent);
        r = 31 * r + Arrays.hashCode(coreUsagePercent);
        return r;
    }
}
