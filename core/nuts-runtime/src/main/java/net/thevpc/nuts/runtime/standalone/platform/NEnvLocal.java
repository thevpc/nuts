package net.thevpc.nuts.runtime.standalone.platform;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.net.NConnectionString;
import net.thevpc.nuts.platform.*;
import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScorableContext;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.runtime.standalone.app.gui.CoreNUtilGui;
import net.thevpc.nuts.runtime.standalone.util.jclass.NJavaSdkUtils;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import net.thevpc.nuts.spi.NComponentScope;
import net.thevpc.nuts.spi.NScopeType;
import net.thevpc.nuts.util.*;
import net.thevpc.nuts.collections.NMaps;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.awt.DisplayMode;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.function.Function;
import net.thevpc.nuts.runtime.standalone.executor.system.NSysExecUtils;
import net.thevpc.nuts.text.NMsg;

@NComponentScope(NScopeType.WORKSPACE)
public class NEnvLocal extends NEnvBase {
    // package visible so that the linux probe publishes the same figure rather
    // than carrying a second copy of the table
    static final Map<String, Double> KNOWN_BANDWIDTH_GBPS = NMaps.of(
            "NVIDIA GeForce RTX 3060", 360.0,
            "NVIDIA GeForce RTX 3060 Ti", 448.0,
            "NVIDIA GeForce RTX 4060", 272.0,
            "NVIDIA GeForce RTX 4070", 504.0,
            "NVIDIA GeForce RTX 4090", 1008.0
            // extend as needed
    );

    protected volatile boolean initialized;
    // re-entrance guard : probing the shell runs NExec, which may query this env
    private boolean initializing;
    private static final Pattern VERSION_PATTERN = Pattern.compile("[0-9]+(\\.[0-9]+)+");
    protected boolean nativeImage;
    private static final MethodHandle TOTAL_MEM_HANDLE;
    private static final MethodHandle FREE_MEM_HANDLE;

    static {
        TOTAL_MEM_HANDLE = resolve("getTotalMemorySize", "getTotalPhysicalMemorySize");
        FREE_MEM_HANDLE = resolve("getFreeMemorySize", "getFreePhysicalMemorySize");
    }

    private static MethodHandle resolve(String preferredName, String fallbackName) {
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        for (String name : new String[]{preferredName, fallbackName}) {
            try {
                Method m = OperatingSystemMXBean.class.getMethod(name);
                return lookup.unreflect(m);
            } catch (NoSuchMethodException | IllegalAccessException ignored) {
                // try next
            }
        }
        return null; // neither available — shouldn't happen, but be defensive
    }

    private static long invoke(MethodHandle handle) {
        if (handle == null) return -1L;
        try {
            OperatingSystemMXBean os =
                    ManagementFactory.getOperatingSystemMXBean();
            return (long) handle.invoke(os);
        } catch (Throwable t) {
            return -1L;
        }
    }

    @Override
    public NEnv refresh() {
        return new NEnvLocal();
    }

    @Override
    public String pid() {
        return NWorkspaceExt.of().getModel().getPid();
    }

    private void init() {
        if (this.initialized) {
            return;
        }
        synchronized (this) {
            if (this.initialized || this.initializing) {
                return;
            }
            this.initializing = true;
            try {
                init0();
                this.initialized = true;
            } finally {
                this.initializing = false;
            }
        }
    }

    private void init0() {
        {
            this.os = NId.get(CorePlatformUtils.getPlatformOs()).get();
            NId platformOsDist = CorePlatformUtils.getPlatformOsDist();
            if (platformOsDist == null) {
                platformOsDist = NId.of("default");
            }
            this.osDist = platformOsDist;
            this.java = NJavaSdkUtils.of().createJdkId(System.getProperty("java.version"));
            this.arch = NId.get(System.getProperty("os.arch")).get();
            this.archFamily = NArchFamily.current();
            this.userHome = System.getProperty("user.home");
            this.userName = System.getProperty("user.name");
            this.nativeImage = "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));
            NOsFamily nOsFamily = osFamily();
            if(nOsFamily==NOsFamily.WINDOWS) {
                boolean ok=false;
                if (!ok) {
                    try {
                        String[] cmd = {
                                "powershell", "-NoProfile", "-Command", "& {" +
                                "$os='Windows'; " +
                                "$osver=[System.Environment]::OSVersion.Version.ToString(); " +
                                "$arch=$env:PROCESSOR_ARCHITECTURE; " +
                                "$user=$env:USERNAME; $homedir=$env:USERPROFILE; " +
                                "$shell=(Get-Process -Id $PID).Name; " +
                                "$shellver=$PSVersionTable.PSVersion.ToString(); " +
                                "Write-Output ($os+'|'+$osver+'|'+$user+'|'+$homedir+'|'+$shell+'|'+$shellver+'|'+$arch)}"
                        };
                        String result = NExec.ofSystem(cmd).grabbedAll();
                        if (!NBlankable.isBlank(result)) {
                            List<String> cols = NStringUtils.split(result.trim(), "|", true, false);
                            if (cols.size() >= 6) {
                                String luname = cols.get(0).toLowerCase();
                                os = NId.of(null, cols.get(0), cols.get(1));
                                shellFamily = NShellFamily.parse(cols.get(4)).orElse(NShellFamily.WIN_POWER_SHELL);
                                shell = NId.of(null, NStringUtils.firstNonBlank(cols.get(4), shellFamily.id()), cols.get(5));
                                rootUserName = getWindowsAdminName(NShellFamily.WIN_POWER_SHELL);
                                ok = true;
                            }
                        }
                    } catch (Exception ex) {
                        // not posix
                    }
                }
                if (!ok) {
                    try {
                        String[] cmd = {"cmd", "/c", "echo Windows^|%OS%^|%USERNAME%^|%USERPROFILE%^|cmd^|unknown^|%PROCESSOR_ARCHITECTURE%"};
                        String result = NExec.ofSystem(cmd).grabbedAll();
                        if (!NBlankable.isBlank(result)) {
                            List<String> cols = NStringUtils.split(result, "|", false, false);
                            if (cols.size() >= 6) {
                                shellFamily = NShellFamily.WIN_CMD;
                                shell = NId.of(null, shellFamily.id(), os.version());
                                rootUserName = getWindowsAdminName(NShellFamily.WIN_CMD);
                                ok = true;
                            }
                        }
                    } catch (Exception ex) {
                        // not posix
                    }
                }
                if (!ok) {
                    os = NId.BLANK;
                    shellFamily = NShellFamily.WIN_CMD;
                    shell = NId.of(null, shellFamily.id(), os.version());
                    rootUserName = "Administrator";
                }
                rootUserName = getWindowsAdminName(shellFamily());
            }else if(osFamily.isPosix()){
                rootUserName = "root";
                //test for posix
                try {
                    String result = NExec.ofSystem("sh","-c",
                            "echo -n \"$(uname -s)|$(uname -r)|$(uname -m)|$(whoami)|${HOME}|$SHELL\"; " +
                                    "echo -n \"|${BASH_VERSION:-${ZSH_VERSION:-${FISH_VERSION:-$KSH_VERSION}}}|\";"+
                                    "v=$($SHELL --version 2>/dev/null | head -n1 || " +
                                    "$SHELL -version 2>/dev/null | head -n1 || " +
                                    "$SHELL version 2>/dev/null | head -n1 || echo unknown); " +
                                    "echo \"$v\""
                            ).grabbedAll();

                    if (!NBlankable.isBlank(result)) {
                        List<String> cols = NStringUtils.split(result, "|", false, false);
                        if (cols.size() >= 7) {
                            shellFamily = NShellFamily.parse(cols.get(5)).orElse(NShellFamily.SH);
                            shell = NId.of(null, shellFamily.id(), resolvePosixShellVersion(cols));
                        }
                    }
                } catch (Exception ex) {
                    // not posix
                }
            }
            if(shell()==null){
                shell=NId.BLANK;
            }
        }
    }

    private volatile String kernelVersion;
    private volatile String cpuModel;
    private volatile int physicalCores = -1;
    private volatile int logicalCores = -1;
    private volatile String hardwareVendor;
    private volatile String hardwareModel;
    private volatile String hardwareVersion;
    private volatile String boardName;
    private volatile String biosVersion;

    private static String readSmallFile(String path) {
        try {
            Path p = Paths.get(path);
            if (Files.isRegularFile(p) && Files.size(p) < 8192) {
                String v = new String(Files.readAllBytes(p), StandardCharsets.UTF_8).trim();
                return v;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    @Override
    public String kernelVersion() {
        if (kernelVersion == null) {
            String v = System.getProperty("os.version", "");
            if (NBlankable.isBlank(v)) {
                v = readSmallFile("/proc/sys/kernel/osrelease");
            }
            kernelVersion = v == null ? "" : v.trim();
        }
        return kernelVersion;
    }

    @Override
    public String cpuModel() {
        if (cpuModel == null) {
            String model = "";
            if (osFamily() == NOsFamily.LINUX || osFamily() == NOsFamily.UNIX) {
                try {
                    Path cpuinfo = Paths.get("/proc/cpuinfo");
                    if (Files.isRegularFile(cpuinfo)) {
                        for (String line : Files.readAllLines(cpuinfo)) {
                            int idx = line.indexOf(':');
                            if (idx <= 0) {
                                continue;
                            }
                            String k = line.substring(0, idx).trim().toLowerCase(Locale.ROOT);
                            if (k.equals("model name") || k.equals("hardware") || k.equals("processor")) {
                                String v = line.substring(idx + 1).trim();
                                if (!v.isEmpty() && !v.matches("\\d+")) {
                                    model = v;
                                    break;
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (model.isEmpty()) {
                String v = System.getenv("PROCESSOR_IDENTIFIER");
                if (!NBlankable.isBlank(v)) {
                    model = v;
                }
            }
            cpuModel = model;
        }
        return cpuModel;
    }

    @Override
    public int logicalCores() {
        if (logicalCores < 0) {
            logicalCores = Math.max(1, Runtime.getRuntime().availableProcessors());
        }
        return logicalCores;
    }

    @Override
    public int physicalCores() {
        if (physicalCores < 0) {
            int physical = 0;
            if (osFamily() == NOsFamily.LINUX || osFamily() == NOsFamily.UNIX) {
                try {
                    Path cpuinfo = Paths.get("/proc/cpuinfo");
                    if (Files.isRegularFile(cpuinfo)) {
                        Set<String> coreIds = new LinkedHashSet<>();
                        int coresPerSocket = 0;
                        int physicalIds = 0;
                        Set<String> seenPhysical = new LinkedHashSet<>();
                        int processors = 0;
                        for (String line : Files.readAllLines(cpuinfo)) {
                            int idx = line.indexOf(':');
                            if (idx <= 0) {
                                continue;
                            }
                            String k = line.substring(0, idx).trim().toLowerCase(Locale.ROOT);
                            String v = line.substring(idx + 1).trim();
                            if (k.equals("processor")) {
                                processors++;
                            } else if (k.equals("core id")) {
                                coreIds.add(v);
                            } else if (k.equals("cpu cores")) {
                                try {
                                    coresPerSocket = Math.max(coresPerSocket, Integer.parseInt(v));
                                } catch (Exception ignored) {
                                }
                            } else if (k.equals("physical id")) {
                                if (seenPhysical.add(v)) {
                                    physicalIds++;
                                }
                            }
                        }
                        if (!coreIds.isEmpty()) {
                            physical = coreIds.size() * Math.max(1, physicalIds);
                        } else if (coresPerSocket > 0) {
                            physical = coresPerSocket * Math.max(1, physicalIds);
                        } else if (processors > 0) {
                            physical = processors;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            physicalCores = physical > 0 ? physical : logicalCores();
        }
        return physicalCores;
    }

    @Override
    public String hardwareVendor() {
        if (hardwareVendor == null) {
            String v = readSmallFile("/sys/class/dmi/id/sys_vendor");
            hardwareVendor = v == null ? "" : v;
        }
        return hardwareVendor;
    }

    @Override
    public String hardwareModel() {
        if (hardwareModel == null) {
            String v = readSmallFile("/sys/class/dmi/id/product_name");
            hardwareModel = v == null ? "" : v;
        }
        return hardwareModel;
    }

    @Override
    public String hardwareVersion() {
        if (hardwareVersion == null) {
            String v = readSmallFile("/sys/class/dmi/id/product_version");
            hardwareVersion = v == null ? "" : v;
        }
        return hardwareVersion;
    }

    @Override
    public String boardName() {
        if (boardName == null) {
            String v = readSmallFile("/sys/class/dmi/id/board_name");
            boardName = v == null ? "" : v;
        }
        return boardName;
    }

    @Override
    public String biosVersion() {
        if (biosVersion == null) {
            String v = readSmallFile("/sys/class/dmi/id/bios_version");
            biosVersion = v == null ? "" : v;
        }
        return biosVersion;
    }

    private volatile String osDistName;

    @Override
    public String osDistributionName() {
        if (osDistName == null) {
            String v = "";
            try {
                java.util.Map<String, String> m = CorePlatformUtils.getOsDistMap();
                v = m.get("distName");
                if (NBlankable.isBlank(v)) {
                    v = m.get("distId");
                }
            } catch (Throwable ignored) {
            }
            if (NBlankable.isBlank(v)) {
                v = System.getProperty("os.name", "");
            }
            osDistName = v == null ? "" : v.trim();
        }
        return osDistName;
    }

    @Override
    public NRam ram() {
        if (osFamily() == NOsFamily.LINUX) {
            try {
                Path meminfo = Paths.get("/proc/meminfo");
                if (Files.isReadable(meminfo)) {
                    long total = -1, free = -1, avail = -1, cached = 0, buffers = 0, swapTotal = 0, swapFree = 0;
                    for (String line : Files.readAllLines(meminfo)) {
                        int idx = line.indexOf(':');
                        if (idx <= 0) {
                            continue;
                        }
                        String k = line.substring(0, idx).trim();
                        String rest = line.substring(idx + 1).trim();
                        int sp = rest.indexOf(' ');
                        long kb;
                        try {
                            kb = Long.parseLong(sp >= 0 ? rest.substring(0, sp) : rest);
                        } catch (Exception e) {
                            continue;
                        }
                        long bytes = kb * 1024L;
                        switch (k) {
                            case "MemTotal": total = bytes; break;
                            case "MemFree": free = bytes; break;
                            case "MemAvailable": avail = bytes; break;
                            case "Cached": cached = bytes; break;
                            case "Buffers": buffers = bytes; break;
                            case "SwapTotal": swapTotal = bytes; break;
                            case "SwapFree": swapFree = bytes; break;
                        }
                    }
                    if (total > 0) {
                        if (free < 0) free = 0;
                        if (avail < 0) avail = free + cached + buffers;
                        long used = Math.max(0, total - avail);
                        long swapUsed = Math.max(0, swapTotal - swapFree);
                        return new NRam("RAM", total, used, free, avail, cached, buffers, swapTotal, swapUsed, swapFree);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        long total = invoke(TOTAL_MEM_HANDLE);
        long free = invoke(FREE_MEM_HANDLE);
        long used = total - free;
        return new NRam("RAM", total, used, free, free, 0, 0, 0, 0, 0);
    }

    @Override
    public List<NGpuDevice> gpus() {
        // on linux the kernel exposes vendor, pci identity, bound module and
        // device count as plain files, which enumerates every adapter rather
        // than only the ones a vendor tool reports, and carries the extra
        // capabilities declared by NGpuDevice. Falls through to the
        // generic detection below when that reading is unavailable.
        switch (osFamily()) {
            case LINUX:
            case UNIX: {
                List<NGpuDevice> detailed = NLinuxGpuProbe.gpus();
                if (!detailed.isEmpty()) {
                    return detailed;
                }
                break;
            }
        }
        List<NGpuDevice> result = tryNvidiaSmi();
        if (result.isEmpty()) {
            switch (osFamily()) {
                case WINDOWS: {
                    result = tryWindowsWmic();
                    break;
                }
                case LINUX:
                case UNIX: {
                    result = tryLinuxSysfs();
                    break;
                }
                case MACOS: {
                    result = tryMacSystemProfiler();
                    break;
                }
                default: {
                    result = Collections.emptyList();
                }
            }
        }
        return DefaultNGpuDevice.orderWithPrimaryFirst(result);
    }

    // --- NVIDIA: nvidia-smi reports MiB, convert to bytes ---
    private static List<NGpuDevice> tryNvidiaSmi() {
        List<NGpuDevice> list = new ArrayList<>();
        try {
            for (String line : NStringUtils.splitLines(NExec.ofSystem("nvidia-smi",
                            "--query-gpu=name,memory.total,memory.used,memory.free,compute_cap,pcie.link.gen.current,pcie.link.gen.max,pcie.link.width.current,pcie.link.width.max",
                            "--format=csv,noheader,nounits")
                    .grabbedAll())) {
                String[] parts = line.split(",\\s*");
                if (parts.length == 9) {
                    String name = parts[0].trim();
                    long totalBytes = Long.parseLong(parts[1].trim()) * 1024L * 1024L;
                    long usedBytes = Long.parseLong(parts[2].trim()) * 1024L * 1024L;
                    long freeBytes = Long.parseLong(parts[3].trim()) * 1024L * 1024L;

                    Map<String, String> caps = new LinkedHashMap<>();
                    caps.put(NGpuDevice.COMPUTE_CAPABILITY, parts[4].trim());
                    caps.put(NGpuDevice.PCIE_GEN_CURRENT, parts[5].trim());
                    caps.put(NGpuDevice.PCIE_GEN_MAX, parts[6].trim());
                    caps.put(NGpuDevice.PCIE_WIDTH_CURRENT, parts[7].trim());
                    caps.put(NGpuDevice.PCIE_WIDTH_MAX, parts[8].trim());

                    Double bw = KNOWN_BANDWIDTH_GBPS.get(name);
                    if (bw != null) {
                        caps.put(NGpuDevice.MEMORY_BANDWIDTH_GBPS, String.valueOf(bw));
                    }

                    list.add(new DefaultNGpuDevice(name, new NRam(name, totalBytes, usedBytes, freeBytes), caps));
                }
            }
        } catch (Exception ignored) {
            //
        }
        return list;
    }

    // --- Linux sysfs: mem_info_vram_total is already in bytes ---
    private static List<NGpuDevice> tryLinuxSysfs() {
        List<NGpuDevice> list = new ArrayList<>();
        try {
            java.io.File drm = new java.io.File("/sys/class/drm");
            java.io.File[] cards = drm.listFiles();
            if (cards != null) {
                for (java.io.File f : cards) {
                    if (!f.getName().matches("card\\d+")) continue;
                    java.io.File totalFile = new java.io.File(f, "device/mem_info_vram_total");
                    java.io.File usedFile = new java.io.File(f, "device/mem_info_vram_used");
                    if (totalFile.exists()) {
                        long totalBytes = NLiteral.of(NPath.of(totalFile).readString().trim()).asLong().orElse(-1L);
                        if (totalBytes >= 0) {
                            long usedBytes = -1;
                            if (usedFile.exists()) {
                                usedBytes = NLiteral.of(NPath.of(usedFile).readString().trim()).asLong().orElse(-1L);
                            }
                            long freeBytes = usedBytes >= 0 ? totalBytes - usedBytes : -1;
                            list.add(new DefaultNGpuDevice(f.getName(), new NRam(f.getName(), totalBytes, usedBytes, freeBytes), Collections.emptyMap()));
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    // --- Windows query: PowerShell Get-CimInstance with WMIC fallback ---
    private static List<NGpuDevice> tryWindowsWmic() {
        List<NGpuDevice> list = new ArrayList<>();
        try {
            for (String line : NStringUtils.splitLines(NExec.ofSystem("powershell", "-NoProfile", "-Command",
                            "Get-CimInstance Win32_VideoController | Select-Object Name,AdapterRAM | ForEach-Object { \"$($_.Name),$($_.AdapterRAM)\" }")
                    .grabbedOut())) {
                String[] parts = line.split(",");
                if (parts.length >= 2 && !NBlankable.isBlank(parts[0])) {
                    String name = parts[0].trim();
                    long totalBytes = -1;
                    if (parts.length > 1 && parts[1].trim().matches("\\d+")) {
                        totalBytes = Long.parseLong(parts[1].trim());
                    }
                    list.add(new DefaultNGpuDevice(name, new NRam(name, totalBytes, -1, -1), new LinkedHashMap<>()));
                }
            }
        } catch (Exception ignored) {
        }
        if (!list.isEmpty()) {
            return list;
        }
        try {
            for (String line : NStringUtils.splitLines(NExec.ofSystem("cmd", "/c",
                            "wmic path win32_VideoController get name,AdapterRAM /format:csv")
                    .grabbedOut())) {
                String[] parts = line.split(",");
                if (parts.length == 3 && !NBlankable.isBlank(parts[1]) && parts[1].matches("\\d+")) {
                    long totalBytes = Long.parseLong(parts[1].trim());
                    String name = parts[2].trim();
                    list.add(new DefaultNGpuDevice(name, new NRam(name, totalBytes, -1, -1), new LinkedHashMap<>()));
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    // --- macOS system_profiler: reports MB or GB text, normalize to bytes ---
    private static List<NGpuDevice> tryMacSystemProfiler() {
        List<NGpuDevice> list = new ArrayList<>();
        try {
            String name = null;
            for (String line : NStringUtils.splitLines(NExec.ofSystem("system_profiler", "SPDisplaysDataType")
                    .grabbedOut())) {
                if (line.startsWith("Chipset Model:")) name = line.substring(14).trim();
                if (line.startsWith("VRAM") && name != null) {
                    String[] tok = line.split(":");
                    String valStr = tok[1].trim().replaceAll("[^0-9]", "");
                    if (!valStr.isEmpty()) {
                        long value = Long.parseLong(valStr);
                        long totalBytes = line.contains("GB")
                                ? value * 1024L * 1024L * 1024L
                                : value * 1024L * 1024L;
                        list.add(new DefaultNGpuDevice(name, new NRam(name, totalBytes, -1, -1), new LinkedHashMap<>()));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    @Override
    protected List<NParallelProcessorRuntime> getParallelProcessorRuntimes0() {
        return DefaultNParallelProcessorDetector.detectAvailable();
    }

    @Override
    protected boolean isParallelProcessorDetectionSupported() {
        return DefaultNParallelProcessorDetector.canProbe();
    }

    @Override
    public boolean isNativeImage() {
        return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));
    }

    @Override
    public String getUserName0() {
        return userName;
    }

    @Override
    public String getUserHome0() {
        return userHome;
    }

    @Override
    protected String getRootUserName0() {
        return rootUserName;
    }

    @Override
    public NId getShell0() {
        init();
        return shell;
    }

    /**
     * The {@code *_VERSION} column (6) describes the {@code sh} running the
     * probe, not the user {@code $SHELL} (a zsh user would get bash's version,
     * or nothing where sh is dash). Column 7 is the first line of
     * {@code $SHELL --version}, so it is preferred unless it confirms column 6.
     */
    private static String resolvePosixShellVersion(List<String> cols) {
        String shVersion = NStringUtils.strip(cols.get(6));
        String shellVersionLine = cols.size() > 7 ? NStringUtils.strip(cols.get(7)) : "";
        if (!shVersion.isEmpty() && shellVersionLine.contains(shVersion)) {
            return shVersion;
        }
        Matcher m = VERSION_PATTERN.matcher(shellVersionLine);
        if (m.find()) {
            return m.group();
        }
        return shVersion;
    }


    public static String getWindowsAdminName(NShellFamily sf) {
        try {
            String[] cmd;
            if(sf==NShellFamily.WIN_CMD){
                // Query WMI via PowerShell for the user account with SID ending in -500
                cmd=new String[]{"cmd.exe", "/c",
                        "wmic useraccount where \"SID like 'S-1-5-%-500' and LocalAccount=true\" get Name /value"};
                for (String line : NStringUtils.splitLines(NExec.ofSystem(cmd).grabbedAll().trim())) {
                    if (!NBlankable.isBlank(line)) {
                        String trimmed = line.trim();
                        if (trimmed.startsWith("Name=")) {
                            String name = trimmed.substring(5).trim();
                            if (!NBlankable.isBlank(name)) {
                                return name;
                            }
                        }
                    }
                }
            }else {
                cmd = new String[]{"powershell", "-NoProfile", "-Command",
                        "(Get-CimInstance Win32_UserAccount -Filter 'LocalAccount=True AND SID LIKE ''%-500''').Name"};
                for (String line : NStringUtils.splitLines(NExec.ofSystem(cmd).grabbedAll())) {
                    if (!NBlankable.isBlank(line)) {
                        return line.trim();
                    }
                }
            }
        } catch (Exception ignored) {}
        // Fallback to English standard if detection fails
        return "Administrator";
    }

    public NConnectionString connectionString() {
        return null;
    }

    @Override
    protected NOsFamily getOsFamily0() {
        return NOsFamily.current();
    }

    @Override
    public NShellFamily getShellFamily0() {
        return NShellFamily.current();
    }

    @Override
    public NId getJava0() {
        init();
        return java;
    }

    @Override
    public NId getOs0() {
        init();
        return os;
    }

    public NId getOsDist0() {
        init();
        return osDist;
    }

    @Override
    public NId getArch0() {
        init();
        return arch;
    }

    @Override
    public NArchFamily getArchFamily0() {
        init();
        return archFamily;
    }

    @Override
    public boolean isGraphicalDesktopEnvironment0() {
        // resolved lazily (and cached by NEnvBase) : the check loads AWT/Swing
        return CoreNUtilGui.isGraphicalDesktopEnvironment();
    }


    @Override
    public NOptional<String> getEnv(String name) {
        return NOptional.of(env().get(name));
    }

    @Override
    public Map<String, String> env() {
        return NWorkspaceExt.of().getSysEnv();
    }

    @NScore(fixed = NScorable.DEFAULT_SCORE)
    public static int getScore(NScorableContext context) {
        Object criteria = context.criteria();
        if (NBlankable.isBlank(criteria)) {
            return NScorable.DEFAULT_SCORE;
        }
        return NScorable.UNSUPPORTED_SCORE;
    }

    @Override
    public String getMachineName0() {
        return NEnvUtils.getMachineName(this, new Function<String[], String>() {
            @Override
            public String apply(String[] cmd) {
                return NExec.ofSystem(cmd)
                        .failFast(true)
                        .grabbedOutOnly();
            }
        });
    }

    @Override
    public String getHostName0() {
        return NEnvUtils.getHostName(this, new Function<String[], String>() {
            @Override
            public String apply(String[] strings) {
                return NExec.ofSystem(strings)
                        .failFast(true)
                        .grabbedOutOnly();
            }
        }, null);
    }

    @Override
    public NOptional<String> which(String commandName) {
        if (NStringUtils.isBlank(commandName)) {
            return NOptional.ofNamedEmpty("command");
        }
        if (NStringUtils.firstIndexOf(commandName, new char[]{'/', '\\'}) >= 0) {
            Path p = Paths.get(commandName);
            if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                return NOptional.of(p.toAbsolutePath().normalize().toString());
            }
            return NOptional.ofNamedEmpty(NMsg.ofC("command not found: %s", commandName));
        }
        Path p = NSysExecUtils.sysWhich(commandName);
        if (p != null) {
            return NOptional.of(p.toString());
        }
        return NOptional.ofNamedEmpty(NMsg.ofC("command not found: %s", commandName));
    }

    @Override
    public List<String> whichAll(String commandName) {
        if (NStringUtils.isBlank(commandName)) {
            return Collections.emptyList();
        }
        if (NStringUtils.firstIndexOf(commandName, new char[]{'/', '\\'}) >= 0) {
            Path p = Paths.get(commandName);
            if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                return Collections.singletonList(p.toAbsolutePath().normalize().toString());
            }
            return Collections.emptyList();
        }
        Path[] ps = NSysExecUtils.sysWhichAll(commandName);
        List<String> list = new ArrayList<>(ps.length);
        for (Path p : ps) {
            list.add(p.toString());
        }
        return list;
    }

    private volatile List<NNetInterface> networkInterfacesCache;
    private volatile List<NFileSystemInfo> fileSystemsCache;
    private volatile List<NPowerSupply> powerSuppliesCache;
    private volatile String desktopWindowManagerCache;

    @Override
    public List<NNetInterface> networkInterfaces() {
        if (networkInterfacesCache == null) {
            synchronized (this) {
                if (networkInterfacesCache == null) {
                    List<NNetInterface> result = new ArrayList<>();
                    try {
                        java.util.Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
                        if (en != null) {
                            for (NetworkInterface ni : Collections.list(en)) {
                                String mac = "";
                                try {
                                    byte[] hw = ni.getHardwareAddress();
                                    if (hw != null && hw.length > 0) {
                                        StringBuilder sb = new StringBuilder();
                                        for (int i = 0; i < hw.length; i++) {
                                            if (i > 0) sb.append(':');
                                            sb.append(String.format("%02X", hw[i] & 0xff));
                                        }
                                        mac = sb.toString();
                                    }
                                } catch (Throwable ignored) {
                                }
                                String ipv4 = "";
                                String ipv6 = "";
                                String fallbackV6 = "";
                                try {
                                    for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                                        if (a.isLoopbackAddress() || a.isLinkLocalAddress()) {
                                            if (a instanceof Inet6Address && fallbackV6.isEmpty()) {
                                                fallbackV6 = a.getHostAddress();
                                            }
                                            continue;
                                        }
                                        String host = a.getHostAddress();
                                        int pct = host.indexOf('%');
                                        if (pct >= 0) host = host.substring(0, pct);
                                        if (a instanceof Inet4Address && ipv4.isEmpty()) {
                                            ipv4 = host;
                                        } else if (a instanceof Inet6Address && ipv6.isEmpty()) {
                                            ipv6 = host;
                                        }
                                    }
                                } catch (Throwable ignored) {
                                }
                                if (ipv6.isEmpty()) {
                                    ipv6 = fallbackV6;
                                    int pct = ipv6.indexOf('%');
                                    if (pct >= 0) ipv6 = ipv6.substring(0, pct);
                                }
                                long speed = 0;
                                try {
                                    java.lang.reflect.Method m = NetworkInterface.class.getMethod("getSpeed");
                                    Object v = m.invoke(ni);
                                    if (v instanceof Number) {
                                        int sp = ((Number) v).intValue();
                                        if (sp > 0) speed = Math.round(sp / 1_000_000.0);
                                    }
                                } catch (Throwable ignored) {
                                }
                                boolean up = true;
                                boolean loopback = false;
                                long mtu = 0;
                                try { up = ni.isUp(); } catch (Throwable ignored) { }
                                try { loopback = ni.isLoopback(); } catch (Throwable ignored) { }
                                try { mtu = Math.max(0, ni.getMTU()); } catch (Throwable ignored) { }
                                result.add(new NNetInterface(ni.getName(), ni.getDisplayName(), mac, ipv4, ipv6,
                                        mtu, speed, up, loopback));
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    networkInterfacesCache = Collections.unmodifiableList(result);
                }
            }
        }
        return networkInterfacesCache;
    }

    private static String decodeMountPath(String s) {
        if (s == null) return "";
        return s.replace("\\040", " ").replace("\\011", "\t").replace("\\012", "\n").replace("\\134", "\\");
    }

    private static final Set<String> PSEUDO_FS = new HashSet<>(Arrays.asList(
            "proc", "sysfs", "devtmpfs", "devpts", "cgroup", "cgroup2", "pstore", "bpf", "tracefs",
            "debugfs", "securityfs", "configfs", "autofs", "mqueue", "hugetlbfs", "fusectl", "rpc_pipefs",
            "nsfs", "efivarfs", "selinuxfs", "ramfs", "squashfs", "binfmt_misc", "fuse.portal",
            "fuse.gvfsd-fuse", "tmpfs", "overlay", "zfs"));
    private static final Set<String> REAL_FS = new HashSet<>(Arrays.asList(
            "ext2", "ext3", "ext4", "xfs", "btrfs", "zfs", "vfat", "fat", "ntfs", "ntfs3", "exfat",
            "fuseblk", "f2fs", "jfs", "reiserfs", "hfs", "hfsplus", "apfs", "ufs", "iso9660", "udf", "overlay"));

    @Override
    public List<NFileSystemInfo> fileSystems() {
        if (fileSystemsCache == null) {
            synchronized (this) {
                if (fileSystemsCache == null) {
                    List<NFileSystemInfo> result = new ArrayList<>();
                    Set<String> seen = new LinkedHashSet<>();
                    Path mounts = Paths.get("/proc/mounts");
                    if (Files.isReadable(mounts)) {
                        try {
                            for (String line : Files.readAllLines(mounts)) {
                                String[] p = line.trim().split("\\s+");
                                if (p.length < 3) continue;
                                String device = decodeMountPath(p[0]);
                                String mountPoint = decodeMountPath(p[1]);
                                String fsType = p[2].toLowerCase(Locale.ROOT);
                                if (PSEUDO_FS.contains(fsType)) continue;
                                boolean realDev = device.startsWith("/dev/");
                                if (!realDev && !REAL_FS.contains(fsType)) continue;
                                if (!seen.add(mountPoint)) continue;
                                try {
                                    FileStore fs = Files.getFileStore(Paths.get(mountPoint));
                                    long total = fs.getTotalSpace();
                                    if (total <= 0) continue;
                                    long usable = fs.getUsableSpace();
                                    long used = Math.max(0, total - usable);
                                    boolean removable = mountPoint.startsWith("/media/")
                                            || mountPoint.startsWith("/run/media/")
                                            || mountPoint.startsWith("/mnt/");
                                    result.add(new NFileSystemInfo(mountPoint, device, fsType, total, used,
                                            Math.max(0, usable), fs.isReadOnly(), removable));
                                } catch (Throwable ignored) {
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    } else {
                        try {
                            for (FileStore fs : FileSystems.getDefault().getFileStores()) {
                                long total = fs.getTotalSpace();
                                if (total <= 0) continue;
                                long usable = fs.getUsableSpace();
                                String name = fs.name();
                                if (!seen.add(name)) continue;
                                result.add(new NFileSystemInfo(name, name, fs.type(), total,
                                        Math.max(0, total - usable), Math.max(0, usable), fs.isReadOnly(), false));
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    result.sort(new java.util.Comparator<NFileSystemInfo>() {
                        @Override
                        public int compare(NFileSystemInfo a, NFileSystemInfo b) {
                            if ("/".equals(a.mountPoint())) return -1;
                            if ("/".equals(b.mountPoint())) return 1;
                            return a.mountPoint().compareTo(b.mountPoint());
                        }
                    });
                    fileSystemsCache = Collections.unmodifiableList(result);
                }
            }
        }
        return fileSystemsCache;
    }

    private static long longAttr(String v) {
        if (NBlankable.isBlank(v)) return -1;
        try {
            return Long.parseLong(v.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    @Override
    public List<NPowerSupply> powerSupplies() {
        if (powerSuppliesCache == null) {
            synchronized (this) {
                if (powerSuppliesCache == null) {
                    List<NPowerSupply> result = new ArrayList<>();
                    Path dir = Paths.get("/sys/class/power_supply");
                    if (Files.isDirectory(dir)) {
                        try {
                            List<Path> entries = new ArrayList<>();
                            DirectoryStream<Path> ds = Files.newDirectoryStream(dir);
                            try {
                                for (Path p : ds) entries.add(p);
                            } finally {
                                ds.close();
                            }
                            Collections.sort(entries, new java.util.Comparator<Path>() {
                                @Override
                                public int compare(Path a, Path b) {
                                    return a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
                                }
                            });
                            for (Path p : entries) {
                                String name = p.getFileName().toString();
                                String type = readSmallFile(p.resolve("type").toString());
                                String status = readSmallFile(p.resolve("status").toString());
                                int capacity = (int) longAttr(readSmallFile(p.resolve("capacity").toString()));
                                boolean online = "1".equals(readSmallFile(p.resolve("online").toString()));
                                long ef = longAttr(readSmallFile(p.resolve("energy_full").toString()));
                                if (ef < 0) ef = longAttr(readSmallFile(p.resolve("charge_full").toString()));
                                long en = longAttr(readSmallFile(p.resolve("energy_now").toString()));
                                if (en < 0) en = longAttr(readSmallFile(p.resolve("charge_now").toString()));
                                long ed = longAttr(readSmallFile(p.resolve("energy_full_design").toString()));
                                if (ed < 0) ed = longAttr(readSmallFile(p.resolve("charge_full_design").toString()));
                                long pn = longAttr(readSmallFile(p.resolve("power_now").toString()));
                                long vn = longAttr(readSmallFile(p.resolve("voltage_now").toString()));
                                long cc = longAttr(readSmallFile(p.resolve("cycle_count").toString()));
                                String tech = readSmallFile(p.resolve("technology").toString());
                                result.add(new NPowerSupply(name, type, status, capacity, online,
                                        ef, en, ed, pn, vn, cc, tech));
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    powerSuppliesCache = Collections.unmodifiableList(result);
                }
            }
        }
        return powerSuppliesCache;
    }

    @Override
    public List<String> displayModes() {
        List<String> result = new ArrayList<>();
        try {
            if (GraphicsEnvironment.isHeadless()) {
                return result;
            }
            GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
            for (GraphicsDevice d : ge.getScreenDevices()) {
                DisplayMode m = d.getDisplayMode();
                if (m == null) continue;
                String v = m.getWidth() + "\u00d7" + m.getHeight();
                if (m.getRefreshRate() > 0) v += " @ " + m.getRefreshRate() + " Hz";
                result.add(v);
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    private static Map<String, String> readIni(Path file) {
        Map<String, String> map = new LinkedHashMap<>();
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > 256 * 1024) return map;
            String section = "";
            for (String line : Files.readAllLines(file)) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#") || t.startsWith(";")) continue;
                if (t.startsWith("[") && t.endsWith("]")) {
                    section = t.substring(1, t.length() - 1).trim();
                    continue;
                }
                int eq = t.indexOf('=');
                if (eq > 0) {
                    String k = t.substring(0, eq).trim();
                    String v = t.substring(eq + 1).trim();
                    map.put(section.isEmpty() ? k : section + "." + k, v);
                }
            }
        } catch (Throwable ignored) {
        }
        return map;
    }

    private String gsettings(String key) {
        try {
            String out = NExec.ofSystem("sh", "-c", "gsettings get " + key + " 2>/dev/null").grabOutOnly().grabbedOut();
            if (!NBlankable.isBlank(out)) {
                String t = out.trim();
                if (t.length() >= 2 && ((t.startsWith("'") && t.endsWith("'")) || (t.startsWith("\"") && t.endsWith("\"")))) {
                    return t.substring(1, t.length() - 1);
                }
                return t;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private Path userConfig(String... parts) {
        Path p = Paths.get(System.getProperty("user.home", "."));
        for (String s : parts) p = p.resolve(s);
        return p;
    }

    private String desktopConfigValue(String kdeKey, String gtk3Key, String gsettingsKey) {
        Map<String, String> kde = readIni(userConfig(".config", "kdeglobals"));
        Map<String, String> gtk3 = readIni(userConfig(".config", "gtk-3.0", "settings.ini"));
        String v = kde.get(kdeKey);
        if (NBlankable.isBlank(v)) v = gtk3.get(gtk3Key);
        if (NBlankable.isBlank(v) && gsettingsKey != null) v = gsettings(gsettingsKey);
        return v == null ? "" : v.trim();
    }

    @Override
    public String desktopTheme() {
        return desktopConfigValue("General.ColorScheme", "Settings.gtk-theme-name", "org.gnome.desktop.interface gtk-theme");
    }

    @Override
    public String desktopIconTheme() {
        return desktopConfigValue("Icons.Theme", "Settings.gtk-icon-theme-name", "org.gnome.desktop.interface icon-theme");
    }

    @Override
    public String desktopFont() {
        return desktopConfigValue("General.font", "Settings.gtk-font-name", "org.gnome.desktop.interface font-name");
    }

    @Override
    public String desktopCursorTheme() {
        return desktopConfigValue("General.cursorTheme", "Settings.gtk-cursor-theme-name", "org.gnome.desktop.interface cursor-theme");
    }

    @Override
    public String desktopWindowManager() {
        if (desktopWindowManagerCache == null) {
            String found = "";
            if (osFamily() == NOsFamily.LINUX || osFamily() == NOsFamily.UNIX) {
                try {
                    String[] known = {"kwin_wayland", "kwin_x11", "mutter", "gnome-shell", "xfwm4", "openbox",
                            "sway", "Hyprland", "hyprland", "i3", "bspwm", "awesome", "fluxbox", "icewm",
                            "labwc", "wayfire", "marco", "muffin", "weston", "river", "niri"};
                    Set<String> comms = new HashSet<>();
                    Path proc = Paths.get("/proc");
                    if (Files.isDirectory(proc)) {
                        DirectoryStream<Path> ds = Files.newDirectoryStream(proc);
                        try {
                            for (Path p : ds) {
                                String n = p.getFileName().toString();
                                boolean digits = !n.isEmpty();
                                for (int i = 0; i < n.length(); i++) {
                                    if (!Character.isDigit(n.charAt(i))) { digits = false; break; }
                                }
                                if (!digits) continue;
                                String comm = readSmallFile(p.resolve("comm").toString());
                                if (!comm.isEmpty()) comms.add(comm);
                            }
                        } finally {
                            ds.close();
                        }
                    }
                    String[][] map = {
                            {"kwin_wayland", "KWin (Wayland)"}, {"kwin_x11", "KWin (X11)"},
                            {"mutter", "Mutter"}, {"gnome-shell", "GNOME Shell"}, {"xfwm4", "Xfwm4"},
                            {"openbox", "Openbox"}, {"sway", "Sway"}, {"Hyprland", "Hyprland"},
                            {"hyprland", "Hyprland"}, {"i3", "i3"}, {"bspwm", "bspwm"},
                            {"awesome", "Awesome"}, {"fluxbox", "Fluxbox"}, {"icewm", "IceWM"},
                            {"labwc", "labwc"}, {"wayfire", "Wayfire"}, {"marco", "Marco"},
                            {"muffin", "Muffin"}, {"weston", "Weston"}, {"river", "River"}, {"niri", "niri"}
                    };
                    for (String[] m : map) {
                        if (comms.contains(m[0])) { found = m[1]; break; }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (found.isEmpty()) {
                String de = firstEnvLocal("XDG_CURRENT_DESKTOP", "DESKTOP_SESSION");
                found = de;
            }
            desktopWindowManagerCache = found;
        }
        return desktopWindowManagerCache;
    }

    private static String firstEnvLocal(String... names) {
        Map<String, String> env = System.getenv();
        for (String n : names) {
            String v = env.get(n);
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    @Override
    public String terminalName() {
        Map<String, String> env = System.getenv();
        String v = env.get("TERM_PROGRAM");
        if (v == null || v.trim().isEmpty()) v = env.get("TERM");
        return v == null ? "" : v.trim();
    }

    @Override
    public String terminalVersion() {
        String v = System.getenv("TERM_PROGRAM_VERSION");
        return v == null ? "" : v.trim();
    }
}
