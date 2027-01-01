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
        long total = invoke(TOTAL_MEM_HANDLE);
        long free = invoke(FREE_MEM_HANDLE);
        long used = total - free;
        return new NRam("RAM", total, used, free);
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
}

