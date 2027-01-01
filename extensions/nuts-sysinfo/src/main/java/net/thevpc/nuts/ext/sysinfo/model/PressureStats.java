package net.thevpc.nuts.ext.sysinfo.model;

/**
 * Linux PSI (pressure stall information) values from {@code /proc/pressure}.
 */
public record PressureStats(Line cpuSome, Line memorySome, Line memoryFull, Line ioSome, Line ioFull) {

    /** One PSI line ({@code some} or {@code full}) in microseconds. */
    public record Line(double avg10, double avg60, double avg300, long totalMicros) {
        public Line {
            if (!Double.isFinite(avg10)) avg10 = Double.NaN;
            if (!Double.isFinite(avg60)) avg60 = Double.NaN;
            if (!Double.isFinite(avg300)) avg300 = Double.NaN;
        }

        public static Line empty() {
            return new Line(Double.NaN, Double.NaN, Double.NaN, -1);
        }

        public boolean available() {
            return Double.isFinite(avg10);
        }
    }

    public PressureStats {
        cpuSome = cpuSome == null ? Line.empty() : cpuSome;
        memorySome = memorySome == null ? Line.empty() : memorySome;
        memoryFull = memoryFull == null ? Line.empty() : memoryFull;
        ioSome = ioSome == null ? Line.empty() : ioSome;
        ioFull = ioFull == null ? Line.empty() : ioFull;
    }

    public static PressureStats empty() {
        return new PressureStats(Line.empty(), Line.empty(), Line.empty(), Line.empty(), Line.empty());
    }

    public boolean available() {
        return cpuSome.available() || memorySome.available() || ioSome.available();
    }
}
