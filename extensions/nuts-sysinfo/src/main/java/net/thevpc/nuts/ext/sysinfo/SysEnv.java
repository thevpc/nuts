package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.platform.NEnv;
import net.thevpc.nuts.platform.NGpuDevice;
import net.thevpc.nuts.platform.NOsFamily;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Fail-safe boundary to Nuts platform facts for the sysinfo samplers. */
final class SysEnv {
    private SysEnv() {
    }

    static NEnv env() {
        try {
            return NEnv.of();
        } catch (Throwable t) {
            return null;
        }
    }

    static NOsFamily osFamily() {
        NEnv env = env();
        if (env != null) {
            try {
                NOsFamily f = env.osFamily();
                if (f != null && f != NOsFamily.UNKNOWN) {
                    return f;
                }
            } catch (Throwable ignored) {
            }
        }
        String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (name.contains("win")) return NOsFamily.WINDOWS;
        if (name.contains("mac") || name.contains("darwin")) return NOsFamily.MACOS;
        if (name.contains("linux")) return NOsFamily.LINUX;
        if (name.contains("nux") || name.contains("nix") || name.contains("bsd") || name.contains("sunos")) {
            return NOsFamily.UNIX;
        }
        return NOsFamily.UNKNOWN;
    }

    static String hostName() {
        NEnv env = env();
        if (env != null) {
            try {
                String h = env.hostName();
                if (h != null && !h.isBlank()) return h;
            } catch (Throwable ignored) {
            }
        }
        String h = System.getenv("HOSTNAME");
        if (h == null || h.isBlank()) h = System.getenv("COMPUTERNAME");
        if (h == null || h.isBlank()) {
            try {
                h = java.net.InetAddress.getLocalHost().getHostName();
            } catch (Throwable ignored) {
            }
        }
        return h == null || h.isBlank() ? "localhost" : h;
    }

    static String osDistribution() {
        NEnv env = env();
        if (env != null) {
            try {
                String s = env.osDistributionName();
                if (s != null && !s.isBlank() && !s.equalsIgnoreCase("unknown")) return s;
            } catch (Throwable ignored) {
            }
        }
        return System.getProperty("os.name", "Unknown OS");
    }

    static String arch() {
        NEnv env = env();
        if (env != null) {
            try {
                String a = env.arch() == null ? null : env.arch().toString();
                if (a != null && !a.isBlank()) return a;
            } catch (Throwable ignored) {
            }
        }
        return System.getProperty("os.arch", "");
    }

    static String javaVersion() {
        return System.getProperty("java.version", "");
    }

    static long totalMemoryFromNuts() {
        return totalMemory();
    }

    static long totalMemory() {
        NEnv env = env();
        if (env != null) {
            try {
                long t = env.ram().total();
                if (t > 0) return t;
            } catch (Throwable ignored) {
            }
        }
        return Runtime.getRuntime().maxMemory();
    }

    static String which(String command) {
        NEnv env = env();
        if (env != null) {
            try {
                String p = env.which(command).orNull();
                if (p != null && !p.isBlank()) return p;
            } catch (Throwable ignored) {
            }
        }
        String path = System.getenv("PATH");
        if (path == null) path = System.getenv("Path");
        if (path != null) {
            for (String dir : path.split(File.pathSeparator)) {
                if (dir.isBlank()) continue;
                for (String suffix : executableSuffixes()) {
                    Path candidate = Path.of(dir, command + suffix);
                    if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                        return candidate.toString();
                    }
                }
            }
        }
        return null;
    }

    private static List<String> executableSuffixes() {
        if (osFamily() == NOsFamily.WINDOWS) {
            List<String> list = new ArrayList<>();
            String pathext = System.getenv("PATHEXT");
            if (pathext != null) {
                for (String s : pathext.split(";")) {
                    if (!s.isBlank()) list.add(s.toLowerCase(Locale.ROOT));
                }
            }
            if (list.isEmpty()) {
                list.add(".exe");
                list.add(".cmd");
                list.add(".bat");
            }
            list.add("");
            return list;
        }
        return List.of("");
    }

    static List<String> gpuNames() {
        List<String> out = new ArrayList<>();
        NEnv env = env();
        if (env == null) return out;
        try {
            List<NGpuDevice> gpus = env.gpus();
            if (gpus != null) {
                for (NGpuDevice g : gpus) {
                    if (g != null && g.name() != null && !g.name().isBlank()) {
                        out.add(g.name());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }
}
