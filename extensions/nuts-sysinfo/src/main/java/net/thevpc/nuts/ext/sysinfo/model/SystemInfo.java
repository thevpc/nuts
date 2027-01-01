package net.thevpc.nuts.ext.sysinfo.model;

import java.util.List;

/** Static description of the machine and the active monitoring backend. */
public record SystemInfo(
        String hostName,
        String osName,
        String osFamily,
        String osDistribution,
        String osVersion,
        String arch,
        String cpuModel,
        int physicalCores,
        int logicalCores,
        long totalMemoryBytes,
        String backendId,
        String backendLabel,
        List<String> gpuNames,
        String javaVersion,
        String connectionString) {

    public SystemInfo {
        gpuNames = gpuNames == null ? List.of() : List.copyOf(gpuNames);
        connectionString = connectionString == null ? "" : connectionString.trim();
    }

    /** Backwards-compatible constructor for local/system snapshots. */
    public SystemInfo(String hostName, String osName, String osFamily, String osDistribution,
                      String osVersion, String arch, String cpuModel, int physicalCores,
                      int logicalCores, long totalMemoryBytes, String backendId, String backendLabel,
                      List<String> gpuNames, String javaVersion) {
        this(hostName, osName, osFamily, osDistribution, osVersion, arch, cpuModel, physicalCores,
                logicalCores, totalMemoryBytes, backendId, backendLabel, gpuNames, javaVersion, "");
    }

    public boolean remote() {
        return !connectionString.isEmpty();
    }

    public String shortOs() {
        String n = osName == null || osName.isBlank() ? osFamily : osName;
        return n == null || n.isBlank() ? "Unknown OS" : n;
    }

    public String summaryLine() {
        StringBuilder sb = new StringBuilder();
        sb.append(shortOs());
        if (arch != null && !arch.isBlank()) {
            sb.append(" \u00b7 ").append(arch);
        }
        if (logicalCores > 0) {
            sb.append(" \u00b7 ").append(logicalCores).append(" threads");
        }
        sb.append(" \u00b7 ").append(Units.formatMemory(totalMemoryBytes)).append(" RAM");
        return sb.toString();
    }
}
