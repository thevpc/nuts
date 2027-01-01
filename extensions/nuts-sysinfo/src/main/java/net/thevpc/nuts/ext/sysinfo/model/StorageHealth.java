package net.thevpc.nuts.ext.sysinfo.model;

/** Identity and optional SMART health summary for one block storage device. */
public record StorageHealth(
        String name,
        String model,
        String vendor,
        String serial,
        long sizeBytes,
        boolean rotational,
        boolean removable,
        String transport,
        boolean smartAvailable,
        boolean smartPassed,
        double temperatureCelsius,
        long powerOnHours,
        long reallocatedSectors,
        String note) {

    public StorageHealth {
        name = name == null ? "" : name;
        model = model == null ? "" : model;
        vendor = vendor == null ? "" : vendor;
        serial = serial == null ? "" : serial;
        transport = transport == null ? "" : transport;
        note = note == null ? "" : note;
        sizeBytes = Math.max(0, sizeBytes);
        powerOnHours = Math.max(-1, powerOnHours);
        reallocatedSectors = Math.max(-1, reallocatedSectors);
        if (!Double.isFinite(temperatureCelsius) || temperatureCelsius <= 0) {
            temperatureCelsius = Double.NaN;
        }
    }

    public String displayName() {
        if (!model.isEmpty()) {
            return model;
        }
        return vendor;
    }
}
