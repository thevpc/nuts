package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.SystemInfo;

import java.util.List;

/** Shared system metadata assembly from Nuts platform facts. */
public final class BackendSupport {
    private BackendSupport() {
    }

    public static SystemInfo info(String backendId, String backendLabel, String cpuModel,
                                  int physicalCores, int logicalCores, long totalMemoryBytes) {
        List<String> gpuNames = SysEnv.gpuNames();
        String osVersion = System.getProperty("os.version", "");
        return new SystemInfo(
                SysEnv.hostName(),
                System.getProperty("os.name", "Unknown OS"),
                SysEnv.osFamily().name(),
                SysEnv.osDistribution(),
                osVersion,
                SysEnv.arch(),
                cpuModel == null || cpuModel.isBlank() ? "Unknown processor" : cpuModel,
                Math.max(0, physicalCores),
                Math.max(0, logicalCores),
                Math.max(0, totalMemoryBytes),
                backendId,
                backendLabel,
                gpuNames,
                SysEnv.javaVersion());
    }
}
