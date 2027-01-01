package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.StorageHealth;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Reads Linux block-device identity from sysfs and optional SMART JSON via smartctl. */
public final class LinuxStorageHealthProbe implements StorageHealthProbe {
    private final Path sysRoot;
    private final Path devRoot;
    private final boolean useSmartctl;

    public LinuxStorageHealthProbe() {
        this(Paths.get("/sys"), Paths.get("/dev"), true);
    }

    public LinuxStorageHealthProbe(Path sysRoot, Path devRoot, boolean useSmartctl) {
        this.sysRoot = sysRoot;
        this.devRoot = devRoot;
        this.useSmartctl = useSmartctl;
    }

    @Override
    public List<StorageHealth> sample() {
        List<StorageHealth> out = new ArrayList<>();
        Path block = sysRoot == null ? null : sysRoot.resolve("block");
        if (block == null || !Files.isDirectory(block)) {
            return out;
        }
        List<Path> dirs = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(block)) {
            for (Path p : ds) {
                String name = p.getFileName().toString();
                if (name.startsWith("loop") || name.startsWith("ram") || name.startsWith("zram")
                        || name.startsWith("dm-") || name.startsWith("md")) {
                    continue;
                }
                if (Files.isDirectory(p.resolve("device")) || name.matches("nvme\\d+n\\d+")
                        || name.matches("mmcblk\\d+") || name.matches("(sd|vd|xvd|hd)[a-z].*")) {
                    dirs.add(p);
                }
            }
        } catch (IOException ignored) {
        }
        Collections.sort(dirs, Comparator.comparing(p -> p.getFileName().toString()));
        for (Path dir : dirs) {
            StorageHealth h = readDevice(dir);
            if (h != null) {
                out.add(h);
            }
        }
        return out;
    }

    private StorageHealth readDevice(Path dir) {
        String name = dir.getFileName().toString();
        Path device = Files.isDirectory(dir.resolve("device")) ? dir.resolve("device") : dir;
        long sectors = parseLong(readTrimmed(dir.resolve("size")), 0);
        long size = sectors > 0 ? sectors * 512L : parseLong(readTrimmed(device.resolve("size")), 0);
        boolean rotational = "1".equals(readTrimmed(dir.resolve("queue/rotational")));
        boolean removable = "1".equals(readTrimmed(dir.resolve("removable")));
        String vendor = readTrimmed(device.resolve("vendor"));
        String model = readTrimmed(device.resolve("model"));
        String serial = readTrimmed(device.resolve("serial"));
        String transport = detectTransport(dir, device, name);
        boolean smartAvailable = false;
        boolean smartPassed = false;
        double temperature = Double.NaN;
        long powerOnHours = -1;
        long reallocated = -1;
        String note = "";
        if (useSmartctl && devRoot != null && Files.exists(devRoot.resolve(name))) {
            CommandRunner.Result result = CommandRunner.run(1500, "smartctl", "-j", "-H", "-A", "-n", "standby",
                    devRoot.resolve(name).toString());
            if (result.output() != null && result.output().trim().startsWith("{")) {
                StorageHealth parsed = parseSmartctlJson(new StorageHealth(name, model, vendor, serial, size,
                        rotational, removable, transport, false, false, Double.NaN, -1, -1, ""), result.output());
                if (parsed != null) {
                    smartAvailable = parsed.smartAvailable();
                    smartPassed = parsed.smartPassed();
                    temperature = parsed.temperatureCelsius();
                    powerOnHours = parsed.powerOnHours();
                    reallocated = parsed.reallocatedSectors();
                    if (model.isEmpty()) model = parsed.model();
                    if (serial.isEmpty()) serial = parsed.serial();
                    note = parsed.note();
                }
            } else {
                note = "SMART unavailable (smartctl missing, unsupported device, or permission required)";
            }
        }
        return new StorageHealth(name, model, vendor, serial, size, rotational, removable, transport,
                smartAvailable, smartPassed, temperature, powerOnHours, reallocated, note);
    }

    public static StorageHealth parseSmartctlJson(StorageHealth base, String json) {
        try {
            if (json == null || !json.trim().startsWith("{")) {
                return null;
            }
            String model = base.model();
            String serial = base.serial();
            String modelName = findString(json, "model_name");
            if (!modelName.isEmpty()) model = modelName;
            String sn = findString(json, "serial_number");
            if (!sn.isEmpty()) serial = sn;
            boolean available = false;
            boolean passed = false;
            java.util.regex.Matcher mPassed = java.util.regex.Pattern
                    .compile("\"smart_status\"\\s*:\\s*\\{[^}]*\"passed\"\\s*:\\s*(true|false)",
                            java.util.regex.Pattern.DOTALL).matcher(json);
            if (mPassed.find()) {
                available = true;
                passed = Boolean.parseBoolean(mPassed.group(1));
            }
            double temp = Double.NaN;
            java.util.regex.Matcher mTemp = java.util.regex.Pattern
                    .compile("\"temperature\"\\s*:\\s*\\{[^}]*\"current\"\\s*:\\s*(-?[0-9.]+)",
                            java.util.regex.Pattern.DOTALL).matcher(json);
            if (mTemp.find()) {
                temp = Double.parseDouble(mTemp.group(1));
            }
            long hours = -1;
            java.util.regex.Matcher mPot = java.util.regex.Pattern
                    .compile("\"power_on_time\"\\s*:\\s*\\{[^}]*\"hours\"\\s*:\\s*([0-9]+)",
                            java.util.regex.Pattern.DOTALL).matcher(json);
            if (mPot.find()) {
                hours = Long.parseLong(mPot.group(1));
            }
            long reallocated = -1;
            java.util.regex.Matcher mNvme = java.util.regex.Pattern
                    .compile("\"nvme_smart_health_information_log\"\\s*:\\s*\\{([^}]*)\\}",
                            java.util.regex.Pattern.DOTALL).matcher(json);
            if (mNvme.find()) {
                available = true;
                String block = mNvme.group(1);
                long h = findLong(block, "power_on_hours", -1);
                if (h >= 0) hours = h;
                long t = findLong(block, "temperature", Long.MIN_VALUE);
                if (t != Long.MIN_VALUE) temp = t;
                long mediaErrors = findLong(block, "media_errors", -1);
                if (mediaErrors >= 0) reallocated = mediaErrors;
            }
            java.util.regex.Matcher mId = java.util.regex.Pattern
                    .compile("\"id\"\\s*:\\s*5\\b").matcher(json);
            if (mId.find()) {
                int tailStart = mId.end();
                int tailEnd = Math.min(json.length(), tailStart + 4000);
                String tail = json.substring(tailStart, tailEnd);
                java.util.regex.Matcher mRaw = java.util.regex.Pattern
                        .compile("\"raw\"\\s*:\\s*\\{[^}]*\"value\"\\s*:\\s*([0-9]+)",
                                java.util.regex.Pattern.DOTALL).matcher(tail);
                if (mRaw.find()) {
                    reallocated = Long.parseLong(mRaw.group(1));
                }
            }
            String note = "";
            if (!available) {
                note = "SMART not reported by device";
            }
            return new StorageHealth(base.name(), model, base.vendor(), serial, base.sizeBytes(),
                    base.rotational(), base.removable(), base.transport(), available, passed, temp, hours,
                    reallocated, note);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String findString(String json, String key) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"" + key + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
                    .matcher(json);
            if (m.find()) {
                return m.group(1).replace("\\\"", "\"").replace("\\\\", "\\").trim();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static long findLong(String json, String key, long fallback) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"" + key + "\"\\s*:\\s*(-?[0-9]+)").matcher(json);
            if (m.find()) {
                return Long.parseLong(m.group(1));
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private static String detectTransport(Path dir, Path device, String name) {
        try {
            Path link = Files.isSymbolicLink(dir.resolve("device")) ? dir.resolve("device") : device;
            Path real = Files.exists(link) ? link.toRealPath() : link;
            String s = real.toString().toLowerCase(Locale.ROOT);
            if (s.contains("nvme")) return "NVMe";
            if (s.contains("usb")) return "USB";
            if (s.contains("virtio")) return "VirtIO";
            if (s.contains("ata") || s.contains("sata") || s.contains("ahci")) return "SATA";
            if (s.contains("scsi") && name.startsWith("sd")) return "SCSI/SATA";
        } catch (Throwable ignored) {
        }
        if (name.startsWith("nvme")) return "NVMe";
        if (name.startsWith("mmcblk")) return "MMC";
        if (name.startsWith("vd")) return "VirtIO";
        return "";
    }

    private static String readTrimmed(Path p) {
        try {
            if (p != null && Files.isReadable(p)) {
                return new String(Files.readAllBytes(p), StandardCharsets.UTF_8).trim();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static long parseLong(String s, long def) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
