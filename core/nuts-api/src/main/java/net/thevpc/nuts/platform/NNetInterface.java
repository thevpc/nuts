package net.thevpc.nuts.platform;

import java.util.Objects;

/** Network interface inventory fact exposed by {@link NEnv}. */
public class NNetInterface {
    private final String name;
    private final String displayName;
    private final String mac;
    private final String ipv4;
    private final String ipv6;
    private final long mtu;
    private final long speedMbps;
    private final boolean up;
    private final boolean loopback;

    public NNetInterface(String name, String displayName, String mac, String ipv4, String ipv6,
                         long mtu, long speedMbps, boolean up, boolean loopback) {
        this.name = name == null ? "" : name;
        this.displayName = displayName == null || displayName.trim().isEmpty() ? this.name : displayName;
        this.mac = mac == null ? "" : mac;
        this.ipv4 = ipv4 == null ? "" : ipv4;
        this.ipv6 = ipv6 == null ? "" : ipv6;
        this.mtu = Math.max(0, mtu);
        this.speedMbps = Math.max(0, speedMbps);
        this.up = up;
        this.loopback = loopback;
    }

    public String name() {
        return name;
    }

    public String displayName() {
        return displayName;
    }

    public String mac() {
        return mac;
    }

    public String ipv4() {
        return ipv4;
    }

    public String ipv6() {
        return ipv6;
    }

    public long mtu() {
        return mtu;
    }

    public long speedMbps() {
        return speedMbps;
    }

    public boolean up() {
        return up;
    }

    public boolean loopback() {
        return loopback;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        NNetInterface that = (NNetInterface) o;
        return mtu == that.mtu && speedMbps == that.speedMbps && up == that.up && loopback == that.loopback
                && Objects.equals(name, that.name) && Objects.equals(displayName, that.displayName)
                && Objects.equals(mac, that.mac) && Objects.equals(ipv4, that.ipv4) && Objects.equals(ipv6, that.ipv6);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, displayName, mac, ipv4, ipv6, mtu, speedMbps, up, loopback);
    }
}
