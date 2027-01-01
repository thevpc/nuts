package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.ext.sysinfo.model.PressureStats;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Reads Linux PSI metrics from {@code /proc/pressure/{cpu,memory,io}}. */
public final class LinuxPressureProbe implements PressureProbe {
    private final Path procRoot;

    public LinuxPressureProbe() {
        this(Paths.get("/proc"));
    }

    public LinuxPressureProbe(Path procRoot) {
        this.procRoot = procRoot;
    }

    @Override
    public PressureStats sample() {
        if (procRoot == null) {
            return PressureStats.empty();
        }
        Path pressure = procRoot.resolve("pressure");
        PressureStats.Line[] cpu = parseFile(pressure.resolve("cpu"));
        PressureStats.Line[] memory = parseFile(pressure.resolve("memory"));
        PressureStats.Line[] io = parseFile(pressure.resolve("io"));
        return new PressureStats(cpu[0], memory[0], memory[1], io[0], io[1]);
    }

    private static PressureStats.Line[] parseFile(Path file) {
        PressureStats.Line some = PressureStats.Line.empty();
        PressureStats.Line full = PressureStats.Line.empty();
        if (file != null && Files.isReadable(file)) {
            try {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                for (String line : text.split("\\R")) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("some ")) {
                        some = parseLine(trimmed.substring(5));
                    } else if (trimmed.startsWith("full ")) {
                        full = parseLine(trimmed.substring(5));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return new PressureStats.Line[]{some, full};
    }

    public static PressureStats.Line parseLine(String values) {
        if (values == null || values.trim().isEmpty()) {
            return PressureStats.Line.empty();
        }
        double avg10 = Double.NaN;
        double avg60 = Double.NaN;
        double avg300 = Double.NaN;
        long total = -1;
        for (String token : values.trim().split("\\s+")) {
            int eq = token.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = token.substring(0, eq);
            String val = token.substring(eq + 1);
            try {
                switch (key) {
                    case "avg10" -> avg10 = Double.parseDouble(val);
                    case "avg60" -> avg60 = Double.parseDouble(val);
                    case "avg300" -> avg300 = Double.parseDouble(val);
                    case "total" -> total = Long.parseLong(val);
                    default -> {
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return new PressureStats.Line(avg10, avg60, avg300, total);
    }
}
