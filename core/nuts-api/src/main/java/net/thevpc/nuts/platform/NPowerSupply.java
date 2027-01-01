package net.thevpc.nuts.platform;

import java.util.Objects;

/** Battery or power adapter state exposed by {@link NEnv}. */
public class NPowerSupply {
    private final String name;
    private final String type;
    private final String status;
    private final int capacityPercent;
    private final boolean online;
    private final long energyFull;
    private final long energyNow;
    private final long energyFullDesign;
    private final long powerNow;
    private final long voltageNow;
    private final long cycleCount;
    private final String technology;

    public NPowerSupply(String name, String type, String status, int capacityPercent, boolean online,
                        long energyFull, long energyNow, long energyFullDesign, long powerNow,
                        long voltageNow, long cycleCount, String technology) {
        this.name = name == null ? "" : name;
        this.type = type == null ? "" : type;
        this.status = status == null ? "" : status;
        this.capacityPercent = capacityPercent;
        this.online = online;
        this.energyFull = energyFull;
        this.energyNow = energyNow;
        this.energyFullDesign = energyFullDesign;
        this.powerNow = powerNow;
        this.voltageNow = voltageNow;
        this.cycleCount = cycleCount;
        this.technology = technology == null ? "" : technology;
    }

    public String name() {
        return name;
    }

    public String type() {
        return type;
    }

    public String status() {
        return status;
    }

    public int capacityPercent() {
        return capacityPercent;
    }

    public boolean online() {
        return online;
    }

    public long energyFull() {
        return energyFull;
    }

    public long energyNow() {
        return energyNow;
    }

    public long energyFullDesign() {
        return energyFullDesign;
    }

    public long powerNow() {
        return powerNow;
    }

    public long voltageNow() {
        return voltageNow;
    }

    public long cycleCount() {
        return cycleCount;
    }

    public String technology() {
        return technology;
    }

    public boolean battery() {
        return "Battery".equalsIgnoreCase(type) || name.startsWith("BAT");
    }

    public double healthPercent() {
        if (energyFull <= 0 || energyFullDesign <= 0) {
            return -1;
        }
        return Math.max(0, Math.min(200, energyFull * 100.0 / energyFullDesign));
    }

    /** Estimated minutes to empty or full, or -1 when unavailable. */
    public int remainingMinutes() {
        if (energyNow <= 0 || powerNow <= 0) {
            return -1;
        }
        double hours = "Charging".equalsIgnoreCase(status)
                ? Math.max(0, energyFull - energyNow) / (double) powerNow
                : energyNow / (double) powerNow;
        return (int) Math.round(hours * 60);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        NPowerSupply that = (NPowerSupply) o;
        return capacityPercent == that.capacityPercent && online == that.online
                && energyFull == that.energyFull && energyNow == that.energyNow
                && energyFullDesign == that.energyFullDesign && powerNow == that.powerNow
                && voltageNow == that.voltageNow && cycleCount == that.cycleCount
                && Objects.equals(name, that.name) && Objects.equals(type, that.type)
                && Objects.equals(status, that.status) && Objects.equals(technology, that.technology);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, type, status, capacityPercent, online, energyFull, energyNow,
                energyFullDesign, powerNow, voltageNow, cycleCount, technology);
    }
}
