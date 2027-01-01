package net.thevpc.nuts.ext.sysinfo.model;

/** Counters and rates for one network interface. */
public record NetInterfaceStats(
        String name,
        String displayName,
        boolean loopback,
        boolean up,
        String mac,
        String ipv4,
        String ipv6,
        long mtu,
        long speedMbps,
        long rxBytes,
        long txBytes,
        double rxRateBytesPerSec,
        double txRateBytesPerSec,
        long rxPackets,
        long txPackets,
        long rxErrors,
        long txErrors,
        long rxDropped,
        long txDropped) {

    public NetInterfaceStats {
        name = name == null ? "" : name;
        displayName = displayName == null || displayName.isBlank() ? name : displayName;
        mac = mac == null ? "" : mac;
        ipv4 = ipv4 == null ? "" : ipv4;
        ipv6 = ipv6 == null ? "" : ipv6;
    }

    public double totalRateBytesPerSec() {
        return rxRateBytesPerSec + txRateBytesPerSec;
    }

    public long totalBytes() {
        return rxBytes + txBytes;
    }

    public String linkLabel() {
        if (!up) {
            return "Down";
        }
        if (speedMbps > 0) {
            if (speedMbps >= 1000) {
                double g = speedMbps / 1000.0;
                return g == Math.rint(g) ? String.format(java.util.Locale.ROOT, "%.0f Gbps", g)
                        : String.format(java.util.Locale.ROOT, "%.1f Gbps", g);
            }
            return speedMbps + " Mbps";
        }
        return "Up";
    }

    public static NetInterfaceStats empty(String name) {
        return new NetInterfaceStats(name, name, false, true, "", "", "", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
