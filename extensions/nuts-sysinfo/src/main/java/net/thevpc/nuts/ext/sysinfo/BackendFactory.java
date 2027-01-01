package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.platform.NOsFamily;

import java.nio.file.Files;
import java.nio.file.Path;

/** Picks the native strategy for the current OS family and falls back safely. */
public final class BackendFactory {
    private BackendFactory() {
    }

    public static MonitorBackend create() {
        NOsFamily os = SysEnv.osFamily();
        try {
            switch (os) {
                case LINUX:
                    if (Files.isReadable(Path.of("/proc/stat")) && Files.isReadable(Path.of("/proc/meminfo"))) {
                        return new LinuxBackend();
                    }
                    break;
                case WINDOWS: {
                    String exe = SysEnv.which("powershell");
                    if (exe == null) {
                        exe = SysEnv.which("pwsh");
                    }
                    if (exe != null) {
                        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
                        return new WindowsBackend(exe, 5000, cores);
                    }
                    break;
                }
                case MACOS:
                    if (Files.isExecutable(Path.of("/bin/sh")) && Files.isExecutable(Path.of("/usr/bin/top"))) {
                        int cores = Math.max(Runtime.getRuntime().availableProcessors(), 1);
                        long total = SysEnv.totalMemoryFromNuts();
                        return new MacOsBackend(cores, total);
                    }
                    break;
                default:
                    break;
            }
        } catch (Throwable ignored) {
        }
        return new JvmBackend();
    }
}
