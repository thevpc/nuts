package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScore;

/** Default implementation of {@link NSystemInfoProvider} discovered by Nuts. */
@NScore(fixed = NScorable.DEFAULT_SCORE)
public class DefaultNSystemInfoProvider implements NSystemInfoProvider {
    public DefaultNSystemInfoProvider() {
    }

    @Override
    public MonitorBackend createBackend() {
        return BackendFactory.create();
    }

    @Override
    public MonitorBackend createRemoteBackend(String connectionString) {
        return new RemoteLinuxBackend(connectionString);
    }

    @Override
    public HardwareSensorProbe createHardwareSensorProbe() {
        return new LinuxHardwareSensorProbe();
    }

    @Override
    public PressureProbe createPressureProbe() {
        return new LinuxPressureProbe();
    }

    @Override
    public StorageHealthProbe createStorageHealthProbe() {
        return new LinuxStorageHealthProbe();
    }
}
