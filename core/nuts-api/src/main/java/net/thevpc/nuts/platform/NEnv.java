package net.thevpc.nuts.platform;

import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.ext.NExtensions;
import net.thevpc.nuts.internal.rpi.NIORPI;
import net.thevpc.nuts.net.NConnectionString;
import net.thevpc.nuts.net.NConnectionStringBuilder;
import net.thevpc.nuts.spi.NComponent;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NOptional;
import net.thevpc.nuts.util.NSupportMode;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NEnv interface.
 *
 * @author thevpc
 * @since 0.8.0
 */
public interface NEnv extends NComponent {
    /**
     * Creates a new instance.
     *
     * @return of result
     */
    static NEnv of() {
        return NExtensions.of(NEnv.class);
    }

    /**
     * Creates a new instance.
     *
     * @param connectionString connection string
     * @return of result
     */
    static NEnv of(NConnectionString connectionString) {
        return NIORPI.of().createEnv(connectionString);
    }

    /**
     * Creates a new instance.
     *
     * @param connectionString connection string
     * @return of result
     */
    static NEnv of(String connectionString) {
        if (NBlankable.isBlank(connectionString)) {
            return NEnv.of();
        }
        return of(NConnectionString.of(connectionString));
    }

    /**
     * Returns the connection string representing the target host for execution.
     * When non-blank, this connection string will be used to connect to a remote host.
     *
     * @return the target host connection string
     * @since 0.8.4
     */
    NConnectionString connectionString();

    /**
     * Os family.
     *
     * @return os family result
     */
    NOsFamily osFamily();

    /**
     * Shell families.
     *
     * @return shell families result
     */
    Set<NShellFamily> shellFamilies();

    /**
     * Root user name.
     *
     * @return root user name result
     */
    String rootUserName();

    /**
     * User name.
     *
     * @return user name result
     */
    String userName();

    /**
     * User home.
     *
     * @return user home result
     */
    String userHome();

    /**
     * Shell family.
     *
     * @return shell family result
     */
    NShellFamily shellFamily();

    /**
     * Shell.
     *
     * @return shell result
     */
    NId shell();

    /**
     * Desktop environment.
     *
     * @return desktop environment result
     */
    NId desktopEnvironment();

    /**
     * Desktop environments.
     *
     * @return desktop environments result
     */
    Set<NId> desktopEnvironments();

    /**
     * Desktop environment family.
     *
     * @return desktop environment family result
     */
    NDesktopEnvironmentFamily desktopEnvironmentFamily();

    /**
     * Desktop environment families.
     *
     * @return desktop environment families result
     */
    Set<NDesktopEnvironmentFamily> desktopEnvironmentFamilies();

    /**
     * Checks if is native image.
     *
     * @return is native image result
     */
    boolean isNativeImage();

    /**
     * Java.
     *
     * @return java result
     */
    NId java();

    /**
     * Os.
     *
     * @return os result
     */
    NId os();

    /**
     * Os dist.
     *
     * @return os dist result
     */
    NId osDist();

    /**
     * Arch.
     *
     * @return arch result
     */
    NId arch();

    /**
     * Arch family.
     *
     * @return arch family result
     */
    NArchFamily archFamily();

    /**
     * Checks if is graphical desktop environment.
     *
     * @return is graphical desktop environment result
     */
    boolean isGraphicalDesktopEnvironment();

    /**
     * Returns the desktop integration support.
     *
     * @param target target
     * @return get desktop integration support result
     */
    NSupportMode getDesktopIntegrationSupport(NDesktopIntegrationItem target);

    /**
     * Desktop path.
     *
     * @return desktop path result
     */
    Path desktopPath();

    /**
     * Returns the env.
     *
     * @param name name
     * @return get env result
     */
    NOptional<String> getEnv(String name);

    /**
     * Env.
     *
     * @return env result
     */
    Map<String, String> env();

    /**
     * Network/DNS hostname (what other machines resolve)
     *
     * @return
     */
    String hostName();

    /**
     * OS-level friendly/computer name (what user sees in System Settings)
     *
     * @return
     */
    String machineName();

    /**
     * Kernel release version (for example {@code 6.8.0-45-generic}).
     *
     * @return kernel version, empty when unknown
     * @since 1.2.0
     */
    default String kernelVersion() {
        return "";
    }

    /**
     * CPU model string (for example {@code 13th Gen Intel(R) Core(TM) i7-13620H}).
     *
     * @return CPU model, empty when unknown
     * @since 1.2.0
     */
    default String cpuModel() {
        return "";
    }

    /**
     * Number of physical CPU cores, or 0 when unknown.
     *
     * @return physical core count
     * @since 1.2.0
     */
    default int physicalCores() {
        return 0;
    }

    /**
     * Number of logical CPUs (hardware threads), or 0 when unknown.
     *
     * @return logical CPU count
     * @since 1.2.0
     */
    default int logicalCores() {
        return 0;
    }

    /**
     * Hardware/board vendor (DMI system vendor).
     *
     * @return hardware vendor, empty when unknown
     * @since 1.2.0
     */
    default String hardwareVendor() {
        return "";
    }

    /**
     * Hardware product/model name (DMI product name).
     *
     * @return hardware model, empty when unknown
     * @since 1.2.0
     */
    default String hardwareModel() {
        return "";
    }

    /**
     * Hardware product version (DMI product version).
     *
     * @return hardware version, empty when unknown
     * @since 1.2.0
     */
    default String hardwareVersion() {
        return "";
    }

    /**
     * Motherboard name (DMI board name).
     *
     * @return board name, empty when unknown
     * @since 1.2.0
     */
    default String boardName() {
        return "";
    }

    /**
     * System firmware/BIOS version.
     *
     * @return BIOS version, empty when unknown
     * @since 1.2.0
     */
    default String biosVersion() {
        return "";
    }

    /**
     * Distribution pretty name (for example {@code openSUSE Tumbleweed}).
     *
     * @return distribution display name, empty when unknown
     * @since 1.2.0
     */
    default String osDistributionName() {
        return "";
    }

    /**
     * Network interface inventory.
     *
     * @return interfaces, empty when unavailable
     * @since 1.2.0
     */
    default List<NNetInterface> networkInterfaces() {
        return java.util.Collections.emptyList();
    }

    /**
     * Mounted filesystem inventory.
     *
     * @return filesystems, empty when unavailable
     * @since 1.2.0
     */
    default List<NFileSystemInfo> fileSystems() {
        return java.util.Collections.emptyList();
    }

    /**
     * Battery and power adapter state.
     *
     * @return power supplies, empty when unavailable
     * @since 1.2.0
     */
    default List<NPowerSupply> powerSupplies() {
        return java.util.Collections.emptyList();
    }

    /**
     * Display modes (resolution, refresh rate when available).
     *
     * @return display mode descriptions, empty when headless/unavailable
     * @since 1.2.0
     */
    default List<String> displayModes() {
        return java.util.Collections.emptyList();
    }

    /**
     * Desktop session type, read from the desktop environment {@code type}
     * property (for example {@code wayland} or {@code x11}).
     *
     * @return session type, empty when unknown
     * @since 1.2.0
     */
    default String desktopSessionType() {
        NId de = desktopEnvironment();
        String v = de == null ? null : de.properties().get("type");
        return v == null ? "" : v.trim();
    }

    /**
     * Desktop session class, read from the desktop environment {@code class}
     * property.
     *
     * @return session class, empty when unknown
     * @since 1.2.0
     */
    default String desktopSessionClass() {
        NId de = desktopEnvironment();
        String v = de == null ? null : de.properties().get("class");
        return v == null ? "" : v.trim();
    }

    /** Desktop/UI theme name, empty when unknown. */
    default String desktopTheme() {
        return "";
    }

    /** Desktop icon theme name, empty when unknown. */
    default String desktopIconTheme() {
        return "";
    }

    /** Desktop UI font description, empty when unknown. */
    default String desktopFont() {
        return "";
    }

    /** Desktop cursor theme name, empty when unknown. */
    default String desktopCursorTheme() {
        return "";
    }

    /** Window manager name, empty when unknown. */
    default String desktopWindowManager() {
        return "";
    }

    /** Terminal program name selected in the environment, empty when unknown. */
    default String terminalName() {
        return "";
    }

    /** Terminal program version, empty when unknown. */
    default String terminalVersion() {
        return "";
    }

    /**
     * CPU RAM
     * @return CPU RAM
     * @since 1.0.0
     */
    NRam ram();

    /**
     * GPU Devices, ordered such that the primary GPU device (if present) is at position 0.
     * @return GPU Devices
     * @since 1.0.0
     */
    List<NGpuDevice> gpus();

    /**
     * Primary GPU Device detected on this environment (always the device at position 0 of {@link #gpus()}).
     * @return Primary GPU Device, empty when none is eligible
     * @since 1.0.0
     */
    default NOptional<NGpuDevice> gpu() {
        return NGpuDevice.primary(gpus());
    }

    /**
     * Parallel processing runtimes available on this environment, each reporting
     * separately whether code targeting it can be executed and whether it can be
     * compiled.
     * <p>
     * This is the software axis, {@link #gpus()} being the hardware one. The two
     * are not interchangeable : a machine holding an NVIDIA device may well
     * expose cuda as runnable but not buildable, which are opposite answers when
     * choosing between a prebuilt artifact and sources.
     *
     * @return available runtimes, empty when none is detected
     * @since 1.0.0
     */
    List<NParallelProcessorRuntime> parallelProcessorRuntimes();

    /**
     * The parallel processing runtime family to use when a single one has to be
     * picked, vendor native stacks winning over cross vendor layers.
     *
     * @return the family, {@link NParallelProcessorFamily#NONE} when probing
     * found none, {@link NParallelProcessorFamily#UNKNOWN} when it could not
     * conclude
     * @since 1.0.0
     */
    NParallelProcessorFamily parallelProcessorFamily();

    /**
     * Returns a fresh NEnv instance with current runtime values.
     *
     * <p>This performs a full re-initialization (may involve SSH commands,
     * process spawns, etc.) and is significantly more expensive than cached
     * property access. Use sparingly when environment state is known to have
     * changed (e.g., after hostname reconfiguration via DHCP).
     *
     * <p>Existing NEnv instances remain valid snapshots — this returns a NEW
     * instance. Replace your reference to use the refreshed values:
     * <pre>
     * env = env.refresh();  // ← Must reassign!
     * </pre>
     *
     * @return new NEnv instance reflecting current environment state
     * @since 0.8.9
     */
    NEnv refresh();

    /**
     * Pid.
     *
     * @return pid result
     */
    String pid();

    /**
     * Resolves the command in the target environment's native coordinates.
     *
     * @param commandName command name to locate
     * @return optional containing the target native path string if found
     * @since 1.0.0
     */
    NOptional<String> which(String commandName);

    /**
     * Resolves all matching command paths in the target environment's native coordinates.
     *
     * @param commandName command name to locate
     * @return list of target native path strings
     * @since 1.0.0
     */
    List<String> whichAll(String commandName);
}

