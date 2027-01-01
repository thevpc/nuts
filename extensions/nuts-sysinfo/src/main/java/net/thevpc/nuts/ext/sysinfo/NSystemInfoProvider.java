package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.NExtensions;
import net.thevpc.nuts.spi.NComponent;

/** Nuts extension point for the reusable system metric backends. */
public interface NSystemInfoProvider extends NComponent {
    static NSystemInfoProvider of() {
        return NExtensions.of().createSupported(NSystemInfoProvider.class,
                net.thevpc.nuts.core.NSession.of()).get();
    }

    MonitorBackend createBackend();

    MonitorBackend createRemoteBackend(String connectionString);

    /** Local hardware sensor probe (hwmon/thermal on Linux); empty when unsupported. */
    default HardwareSensorProbe createHardwareSensorProbe() {
        return HardwareSensorProbe.empty();
    }

    /** Local PSI pressure probe; empty when unsupported. */
    default PressureProbe createPressureProbe() {
        return PressureProbe.empty();
    }

    /** Local storage device identity and SMART health probe; empty when unsupported. */
    default StorageHealthProbe createStorageHealthProbe() {
        return StorageHealthProbe.empty();
    }
}
