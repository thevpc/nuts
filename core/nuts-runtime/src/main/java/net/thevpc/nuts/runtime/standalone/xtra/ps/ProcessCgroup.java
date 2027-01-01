package net.thevpc.nuts.runtime.standalone.xtra.ps;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parses Linux {@code /proc/<pid>/cgroup} into cgroup path, systemd unit and
 * container runtime/id. Shared by the native Linux process collector and tests.
 */
public final class ProcessCgroup {
    private final String cgroupPath;
    private final String systemdUnit;
    private final String containerRuntime;
    private final String containerId;

    private ProcessCgroup(String cgroupPath, String systemdUnit, String containerRuntime, String containerId) {
        this.cgroupPath = cgroupPath == null ? "" : cgroupPath;
        this.systemdUnit = systemdUnit == null ? "" : systemdUnit;
        this.containerRuntime = containerRuntime == null ? "" : containerRuntime;
        this.containerId = containerId == null ? "" : containerId;
    }

    public String cgroupPath() {
        return cgroupPath;
    }

    public String systemdUnit() {
        return systemdUnit;
    }

    public String containerRuntime() {
        return containerRuntime;
    }

    public String containerId() {
        return containerId;
    }

    public String serviceGroup() {
        if (!containerRuntime.isEmpty() && !containerId.isEmpty()) {
            return containerRuntime + ":" + containerId;
        }
        if (!systemdUnit.isEmpty()) {
            return systemdUnit.replaceFirst("^app-", "").replaceFirst("\\.scope$", "");
        }
        if (cgroupPath.isEmpty() || "/".equals(cgroupPath)) {
            return "";
        }
        int slash = cgroupPath.lastIndexOf('/');
        return slash >= 0 && slash < cgroupPath.length() - 1 ? cgroupPath.substring(slash + 1) : cgroupPath;
    }

    public static ProcessCgroup read(long pid) {
        try {
            Path p = Paths.get("/proc", Long.toString(pid), "cgroup");
            if (Files.isRegularFile(p)) {
                return parse(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
        return empty();
    }

    public static ProcessCgroup empty() {
        return new ProcessCgroup("", "", "", "");
    }

    /** Parses the contents of {@code /proc/<pid>/cgroup}. */
    public static ProcessCgroup parse(String content) {
        if (content == null || content.trim().isEmpty()) {
            return empty();
        }
        List<String> paths = new ArrayList<>();
        for (String line : content.split("\\R")) {
            int a = line.indexOf(':');
            int b = a < 0 ? -1 : line.indexOf(':', a + 1);
            if (b < 0 || b + 1 >= line.length()) {
                continue;
            }
            String path = line.substring(b + 1).trim();
            if (!path.isEmpty()) {
                paths.add(path);
            }
        }
        if (paths.isEmpty()) {
            return empty();
        }
        String chosen = paths.get(0);
        for (String p : paths) {
            if (p.startsWith("/")) {
                chosen = p;
                break;
            }
        }
        String rawPath = chosen.trim();
        String lower = rawPath.toLowerCase(Locale.ROOT);
        String containerId = null;
        for (String marker : new String[]{"/docker/", "/docker-", "/libpod-", "/containerd/"}) {
            int idx = lower.lastIndexOf(marker);
            if (idx >= 0) {
                String rest = rawPath.substring(idx + marker.length());
                containerId = firstId(rest);
                if (containerId != null) {
                    String kind = marker.contains("libpod") ? "podman"
                            : (marker.contains("docker") ? "docker" : "container");
                    return new ProcessCgroup(rawPath, "", kind, containerId);
                }
            }
        }
        String[] segs = rawPath.split("/");
        for (int i = segs.length - 1; i >= 0; i--) {
            String seg = segs[i].trim();
            if (seg.isEmpty()) continue;
            String sl = seg.toLowerCase(Locale.ROOT);
            if (sl.startsWith("docker-") && sl.endsWith(".scope")) {
                String id = firstId(seg.substring("docker-".length()));
                return new ProcessCgroup(rawPath, "", "docker", id == null ? "" : id);
            }
            if ((sl.startsWith("libpod-") || sl.startsWith("podman-")) && sl.endsWith(".scope")) {
                int dash = seg.indexOf('-');
                String id = firstId(seg.substring(dash + 1));
                return new ProcessCgroup(rawPath, "", "podman", id == null ? "" : id);
            }
        }
        for (int i = segs.length - 1; i >= 0; i--) {
            String seg = segs[i].trim();
            String sl = seg.toLowerCase(Locale.ROOT);
            if (sl.endsWith(".slice")) {
                continue;
            }
            if (sl.endsWith(".service") || sl.endsWith(".scope")) {
                return new ProcessCgroup(rawPath, seg, "", "");
            }
        }
        return new ProcessCgroup(rawPath, "", "", "");
    }

    private static String firstId(String raw) {
        if (raw == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length() && sb.length() < 12; i++) {
            char c = raw.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            } else if (sb.length() > 0) {
                break;
            }
        }
        return sb.length() >= 4 ? sb.toString() : null;
    }
}
