package net.thevpc.nuts.ext.sysinfo.model;

/**
 * One hardware-monitor reading discovered from sysfs (temperature, fan speed,
 * voltage, power, current, frequency or energy).
 *
 * @param id stable identifier such as {@code hwmon:hwmon3:temp1} or {@code thermal:thermal_zone0}
 * @param chip chip/driver or device name (for example {@code coretemp}, {@code amdgpu}, {@code thermal})
 * @param label human label from the label/type attribute, falling back to the attribute name
 * @param kind sensor kind: {@code temperature}, {@code fan}, {@code voltage}, {@code power},
 *             {@code current}, {@code frequency} or {@code energy}
 * @param unit display unit such as {@code °C}, {@code RPM}, {@code V}, {@code W}, {@code A}, {@code MHz}, {@code J}
 * @param value current value in the stated unit, NaN when unreadable
 * @param min minimum reference value, NaN when unavailable
 * @param max maximum reference value, NaN when unavailable
 * @param critical critical threshold, NaN when unavailable
 */
public record HardwareSensor(
        String id,
        String chip,
        String label,
        String kind,
        String unit,
        double value,
        double min,
        double max,
        double critical) {

    public HardwareSensor {
        id = id == null ? "" : id;
        chip = chip == null ? "" : chip;
        label = label == null ? "" : label;
        kind = kind == null ? "" : kind.toLowerCase(java.util.Locale.ROOT);
        unit = unit == null ? "" : unit;
    }

    public boolean valid() {
        return Double.isFinite(value);
    }

    public boolean hasRange() {
        return Double.isFinite(min) && Double.isFinite(max) && max > min;
    }

    /** Fraction of [min,max] for a gauge, or NaN when there is no usable range. */
    public double fraction() {
        if (!hasRange() || !Double.isFinite(value)) {
            return Double.NaN;
        }
        return Math.max(0, Math.min(1, (value - min) / (max - min)));
    }
}
