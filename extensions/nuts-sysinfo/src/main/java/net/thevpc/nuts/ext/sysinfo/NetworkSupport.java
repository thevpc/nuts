package net.thevpc.nuts.ext.sysinfo;

import net.thevpc.nuts.platform.NEnv;
import net.thevpc.nuts.platform.NNetInterface;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Adapter view over Nut {@code NEnv.networkInterfaces()} for the monitor backends. */
public final class NetworkSupport {
    private NetworkSupport() {
    }

    public record AdapterInfo(String name, String displayName, String mac, String ipv4, String ipv6,
                              long mtu, long speedMbps, boolean up, boolean loopback) {
        public static AdapterInfo empty(String name) {
            return new AdapterInfo(name, name, "", "", "", 0, 0, true, false);
        }
    }

    public static Map<String, AdapterInfo> snapshot() {
        Map<String, AdapterInfo> result = new LinkedHashMap<>();
        NEnv env = SysEnv.env();
        if (env == null) {
            return result;
        }
        try {
            List<NNetInterface> list = env.networkInterfaces();
            if (list == null) {
                return result;
            }
            for (NNetInterface ni : list) {
                AdapterInfo info = new AdapterInfo(ni.name(), ni.displayName(), ni.mac(), ni.ipv4(), ni.ipv6(),
                        ni.mtu(), ni.speedMbps(), ni.up(), ni.loopback());
                result.put(ni.name(), info);
                if (info.displayName() != null && !info.displayName().isBlank()) {
                    result.putIfAbsent(info.displayName().toLowerCase(Locale.ROOT), info);
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    public static AdapterInfo find(Map<String, AdapterInfo> map, String name) {
        if (map == null || name == null) {
            return AdapterInfo.empty(name == null ? "" : name);
        }
        AdapterInfo info = map.get(name);
        if (info == null) {
            info = map.get(name.toLowerCase(Locale.ROOT));
        }
        if (info == null) {
            String lower = name.toLowerCase(Locale.ROOT);
            for (AdapterInfo v : map.values()) {
                if (v.displayName() != null && v.displayName().toLowerCase(Locale.ROOT).equals(lower)) {
                    return v;
                }
            }
        }
        return info == null ? AdapterInfo.empty(name) : info;
    }

    public static String joinAddresses(List<String> values) {
        List<String> v = new ArrayList<>();
        for (String s : values) {
            if (s != null && !s.isBlank()) {
                v.add(s);
            }
        }
        return String.join(", ", v);
    }
}
