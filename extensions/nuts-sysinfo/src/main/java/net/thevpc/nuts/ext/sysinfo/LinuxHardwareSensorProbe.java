package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.HardwareSensor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads Linux hwmon and thermal-zone sensors from sysfs. Values are normalized
 * to human units (degrees Celsius, RPM, volts, watts, amperes, MHz, joules).
 */
public final class LinuxHardwareSensorProbe implements HardwareSensorProbe {
    private static final Pattern TEMP = Pattern.compile("^temp(\\d+)_input$");
    private static final Pattern FAN = Pattern.compile("^fan(\\d+)_input$");
    private static final Pattern IN = Pattern.compile("^in(\\d+)_input$");
    private static final Pattern POWER = Pattern.compile("^power(\\d+)_(average|input)$");
    private static final Pattern CURR = Pattern.compile("^curr(\\d+)_input$");
    private static final Pattern FREQ = Pattern.compile("^freq(\\d+)_input$");
    private static final Pattern ENERGY = Pattern.compile("^energy(\\d+)_input$");
    private static final Pattern THERMAL_ZONE = Pattern.compile("^thermal_zone\\d+$");

    private final Path sysRoot;

    public LinuxHardwareSensorProbe() {
        this(Paths.get("/sys"));
    }

    public LinuxHardwareSensorProbe(Path sysRoot) {
        this.sysRoot = sysRoot;
    }

    @Override
    public List<HardwareSensor> sample() {
        List<HardwareSensor> out = new ArrayList<>();
        if (sysRoot == null) {
            return out;
        }
        scanHwmon(out);
        scanThermal(out);
        return out;
    }

    private void scanHwmon(List<HardwareSensor> out) {
        Path root = sysRoot.resolve("class/hwmon");
        for (Path dir : sortedChildren(root, "hwmon*")) {
            String dirName = dir.getFileName().toString();
            String chip = firstLine(dir.resolve("name"));
            if (chip.isEmpty()) {
                chip = dirName;
            }
            Map<String, TreeSet<Integer>> attrs = new HashMap<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path f : ds) {
                    String name = f.getFileName().toString();
                    collectAttr(attrs, TEMP, "temp", name);
                    collectAttr(attrs, FAN, "fan", name);
                    collectAttr(attrs, IN, "in", name);
                    collectAttr(attrs, POWER, "power", name);
                    collectAttr(attrs, CURR, "curr", name);
                    collectAttr(attrs, FREQ, "freq", name);
                    collectAttr(attrs, ENERGY, "energy", name);
                }
            } catch (IOException ignored) {
            }
            for (Map.Entry<String, TreeSet<Integer>> en : attrs.entrySet()) {
                String kindKey = en.getKey();
                for (int n : en.getValue()) {
                    HardwareSensor s = readHwmon(dir, dirName, chip, kindKey, n);
                    if (s != null) {
                        out.add(s);
                    }
                }
            }
        }
    }

    private static void collectAttr(Map<String, TreeSet<Integer>> attrs, Pattern pattern, String key, String name) {
        Matcher m = pattern.matcher(name);
        if (m.matches()) {
            int n = parseInt(m.group(1), -1);
            if (n >= 0) {
                attrs.computeIfAbsent(key, k -> new TreeSet<>()).add(n);
            }
        }
    }

    private HardwareSensor readHwmon(Path dir, String dirName, String chip, String key, int n) {
        String prefix = key + n;
        String label = firstLine(dir.resolve(prefix + "_label"));
        String id = "hwmon:" + dirName + ":" + prefix;
        switch (key) {
            case "temp": {
                double raw = readDouble(dir.resolve(prefix + "_input"));
                if (!Double.isFinite(raw)) return null;
                return new HardwareSensor(id, chip, label.isEmpty() ? prefix : label, "temperature", "\u00b0C",
                        raw / 1000.0, readScaled(dir.resolve(prefix + "_min"), 1000.0),
                        readScaled(dir.resolve(prefix + "_max"), 1000.0),
                        readScaled(dir.resolve(prefix + "_crit"), 1000.0));
            }
            case "fan": {
                double raw = readDouble(dir.resolve(prefix + "_input"));
                if (!Double.isFinite(raw)) return null;
                return new HardwareSensor(id, chip, label.isEmpty() ? prefix : label, "fan", "RPM",
                        raw, readDouble(dir.resolve(prefix + "_min")), readDouble(dir.resolve(prefix + "_max")),
                        Double.NaN);
            }
            case "in": {
                double raw = readDouble(dir.resolve(prefix + "_input"));
                if (!Double.isFinite(raw)) return null;
                return new HardwareSensor(id, chip, label.isEmpty() ? prefix : label, "voltage", "V",
                        raw / 1000.0, readScaled(dir.resolve(prefix + "_min"), 1000.0),
                        readScaled(dir.resolve(prefix + "_max"), 1000.0), Double.NaN);
            }
            case "power": {
                double raw = readDouble(dir.resolve(prefix + "_average"));
                if (!Double.isFinite(raw)) {
                    raw = readDouble(dir.resolve(prefix + "_input"));
                }
                if (!Double.isFinite(raw)) return null;
                return new HardwareSensor(id, chip, label.isEmpty() ? prefix : label, "power", "W",
                        raw / 1_000_000.0, readScaled(dir.resolve(prefix + "_min"), 1_000_000.0),
                        readScaled(dir.resolve(prefix + "_max"), 1_000_000.0),
                        readScaled(dir.resolve(prefix + "_crit"), 1_000_000.0));
            }
            case "curr": {
                double raw = readDouble(dir.resolve(prefix + "_input"));
                if (!Double.isFinite(raw)) return null;
                return new HardwareSensor(id, chip, label.isEmpty() ? prefix : label, "current", "A",
                        raw / 1000.0, readScaled(dir.resolve(prefix + "_min"), 1000.0),
                        readScaled(dir.resolve(prefix + "_max"), 1000.0), Double.NaN);
            }
            case "freq": {
                double raw = readDouble(dir.resolve(prefix + "_input"));
                if (!Double.isFinite(raw)) return null;
                return new HardwareSensor(id, chip, label.isEmpty() ? prefix : label, "frequency", "MHz",
                        raw / 1_000_000.0, readScaled(dir.resolve(prefix + "_min"), 1_000_000.0),
                        readScaled(dir.resolve(prefix + "_max"), 1_000_000.0), Double.NaN);
            }
            case "energy": {
                double raw = readDouble(dir.resolve(prefix + "_input"));
                if (!Double.isFinite(raw)) return null;
                return new HardwareSensor(id, chip, label.isEmpty() ? prefix : label, "energy", "J",
                        raw / 1_000_000.0, Double.NaN, Double.NaN, Double.NaN);
            }
            default:
                return null;
        }
    }

    private void scanThermal(List<HardwareSensor> out) {
        Path root = sysRoot.resolve("class/thermal");
        for (Path zone : sortedChildren(root, "thermal_zone*")) {
            String zoneName = zone.getFileName().toString();
            double raw = readDouble(zone.resolve("temp"));
            if (!Double.isFinite(raw)) {
                continue;
            }
            String type = firstLine(zone.resolve("type"));
            String label = type.isEmpty() ? zoneName : type;
            out.add(new HardwareSensor("thermal:" + zoneName, "thermal", label, "temperature", "\u00b0C",
                    raw / 1000.0, Double.NaN, thermalTrip(zone, false), thermalTrip(zone, true)));
        }
    }

    private static double thermalTrip(Path zone, boolean critical) {
        double best = Double.NaN;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(zone, "trip_point_*_temp")) {
            for (Path p : ds) {
                String name = p.getFileName().toString();
                double v = readDouble(p) / 1000.0;
                if (!Double.isFinite(v)) {
                    continue;
                }
                if (critical) {
                    if (!Double.isFinite(best) || v < best) {
                        best = v;
                    }
                } else if (!Double.isFinite(best) || v > best) {
                    best = v;
                }
            }
        } catch (IOException ignored) {
        }
        return critical ? best : Double.NaN;
    }

    private static List<Path> sortedChildren(Path root, String glob) {
        if (root == null || !Files.isDirectory(root)) {
            return Collections.emptyList();
        }
        List<Path> list = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root, glob)) {
            for (Path p : ds) {
                list.add(p);
            }
        } catch (IOException ignored) {
        }
        list.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return list;
    }

    private static String firstLine(Path p) {
        if (p == null || !Files.isReadable(p)) {
            return "";
        }
        try {
            String s = Files.readString(p, StandardCharsets.UTF_8).trim();
            int nl = s.indexOf('\n');
            return nl >= 0 ? s.substring(0, nl).trim() : s;
        } catch (Exception ex) {
            return "";
        }
    }

    private static double readDouble(Path p) {
        if (p == null || !Files.isReadable(p)) {
            return Double.NaN;
        }
        try {
            String s = Files.readString(p, StandardCharsets.UTF_8).trim();
            if (s.isEmpty()) {
                return Double.NaN;
            }
            return Double.parseDouble(s);
        } catch (Exception ex) {
            return Double.NaN;
        }
    }

    private static double readScaled(Path p, double scale) {
        double v = readDouble(p);
        return Double.isFinite(v) ? v / scale : Double.NaN;
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
