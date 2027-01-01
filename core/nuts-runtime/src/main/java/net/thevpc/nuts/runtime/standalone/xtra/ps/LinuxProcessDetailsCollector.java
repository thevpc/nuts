package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.io.NProcessDetails;
import net.thevpc.nuts.io.NProcessMemoryMap;
import net.thevpc.nuts.io.NProcessOpenFile;
import net.thevpc.nuts.io.NProcessSocket;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Local Linux collector for on-demand process details from {@code /proc/<pid>}. */
public final class LinuxProcessDetailsCollector {
    private static final String[] STATES = {
            "?", "ESTABLISHED", "SYN_SENT", "SYN_RECV", "FIN_WAIT1", "FIN_WAIT2", "TIME_WAIT",
            "CLOSE", "CLOSE_WAIT", "LAST_ACK", "LISTEN", "CLOSING"
    };

    private final Path procRoot;

    public LinuxProcessDetailsCollector() {
        this(Paths.get("/proc"));
    }

    public LinuxProcessDetailsCollector(Path procRoot) {
        this.procRoot = procRoot;
    }

    public NProcessDetails collect(String processId) {
        if (processId == null || processId.isEmpty()) {
            return NProcessDetails.empty(processId);
        }
        Path dir = procRoot.resolve(processId);
        if (!Files.isDirectory(dir)) {
            return NProcessDetails.empty(processId);
        }
        List<NProcessOpenFile> openFiles = readOpenFiles(dir);
        List<NProcessMemoryMap> maps = readMemoryMaps(dir);
        Map<String, String> env = readEnvironment(dir);
        List<NProcessSocket> sockets = readSockets(openFiles, dir, processId);
        boolean available = openFiles.size() > 0 || maps.size() > 0 || env.size() > 0
                || Files.isReadable(dir.resolve("stat")) || Files.isReadable(dir.resolve("status"));
        return new NProcessDetails(processId, available, openFiles, maps, sockets, env);
    }

    private List<NProcessOpenFile> readOpenFiles(Path dir) {
        List<NProcessOpenFile> out = new ArrayList<NProcessOpenFile>();
        Path fd = dir.resolve("fd");
        if (!Files.isDirectory(fd)) {
            return out;
        }
        try {
            DirectoryStream<Path> ds = Files.newDirectoryStream(fd);
            try {
                for (Path p : ds) {
                    try {
                        String target = Files.readSymbolicLink(p).toString();
                        out.add(new NProcessOpenFile(p.getFileName().toString(), target));
                    } catch (Exception ignored) {
                    }
                }
            } finally {
                ds.close();
            }
        } catch (IOException ignored) {
        }
        Collections.sort(out, new Comparator<NProcessOpenFile>() {
            @Override
            public int compare(NProcessOpenFile a, NProcessOpenFile b) {
                long x = parseLong(a.fd(), Long.MAX_VALUE);
                long y = parseLong(b.fd(), Long.MAX_VALUE);
                int c = Long.compare(x, y);
                return c != 0 ? c : a.fd().compareTo(b.fd());
            }
        });
        return out;
    }

    private List<NProcessMemoryMap> readMemoryMaps(Path dir) {
        List<NProcessMemoryMap> out = new ArrayList<NProcessMemoryMap>();
        List<String> lines = readLines(dir.resolve("maps"));
        for (String line : lines) {
            String[] p = line.trim().split("\\s+", 6);
            if (p.length < 5) {
                continue;
            }
            String path = p.length >= 6 ? p[5].trim() : "";
            out.add(new NProcessMemoryMap(p[0], p[1], p[2], p[3], p[4], path));
        }
        return out;
    }

    private Map<String, String> readEnvironment(Path dir) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        byte[] bytes = readBytes(dir.resolve("environ"));
        if (bytes == null || bytes.length == 0) {
            return out;
        }
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i <= bytes.length; i++) {
            if (i == bytes.length || bytes[i] == 0) {
                if (cur.length() > 0) {
                    String entry = cur.toString();
                    int eq = entry.indexOf('=');
                    if (eq > 0) {
                        out.put(entry.substring(0, eq), entry.substring(eq + 1));
                    } else {
                        out.put(entry, "");
                    }
                    cur.setLength(0);
                }
            } else {
                cur.append((char) (bytes[i] & 0xff));
            }
        }
        return out;
    }

    private List<NProcessSocket> readSockets(List<NProcessOpenFile> openFiles, Path dir, String processId) {
        Set<String> inodes = new HashSet<String>();
        for (NProcessOpenFile f : openFiles) {
            String t = f.target();
            if (t.startsWith("socket:[") && t.endsWith("]")) {
                inodes.add(t.substring("socket:[".length(), t.length() - 1));
            }
        }
        if (inodes.isEmpty()) {
            return Collections.emptyList();
        }
        Path net = dir.resolve("net");
        String comm = readComm(dir, processId);
        List<NProcessSocket> out = new ArrayList<NProcessSocket>();
        readSocketTable(net.resolve("tcp"), "TCP", inodes, out, processId, comm);
        readSocketTable(net.resolve("tcp6"), "TCP6", inodes, out, processId, comm);
        readSocketTable(net.resolve("udp"), "UDP", inodes, out, processId, comm);
        readSocketTable(net.resolve("udp6"), "UDP6", inodes, out, processId, comm);
        Collections.sort(out, new Comparator<NProcessSocket>() {
            @Override
            public int compare(NProcessSocket a, NProcessSocket b) {
                int c = a.protocol().compareTo(b.protocol());
                if (c != 0) return c;
                c = a.localAddress().compareTo(b.localAddress());
                if (c != 0) return c;
                return a.remoteAddress().compareTo(b.remoteAddress());
            }
        });
        return out;
    }

    private void readSocketTable(Path file, String protocol, Set<String> inodes, List<NProcessSocket> out,
                                 String processId, String processName) {
        List<String> lines = readLines(file);
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("sl")) {
                continue;
            }
            String[] p = trimmed.split("\\s+");
            if (p.length < 10) {
                continue;
            }
            String inode = p[9];
            if (!inodes.contains(inode)) {
                continue;
            }
            String local = decodeEndpoint(p[1], protocol.endsWith("6"));
            String remote = decodeEndpoint(p[2], protocol.endsWith("6"));
            String state = decodeState(p[3]);
            out.add(new NProcessSocket(protocol, local, remote, state, inode, processId, processName));
        }
    }

    static String readComm(Path dir, String processId) {
        try {
            Path comm = dir.resolve("comm");
            if (Files.isReadable(comm)) {
                String s = new String(Files.readAllBytes(comm), StandardCharsets.UTF_8).trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        } catch (Exception ignored) {
        }
        return processId == null ? "" : processId;
    }

    /** Decodes Linux {@code /proc/net/*} hex address:port into a printable endpoint. */
    public static String decodeEndpoint(String hexAddressPort, boolean ipv6) {
        if (hexAddressPort == null) {
            return "";
        }
        int colon = hexAddressPort.indexOf(':');
        if (colon <= 0) {
            return hexAddressPort;
        }
        String hex = hexAddressPort.substring(0, colon);
        String portHex = hexAddressPort.substring(colon + 1);
        int port = (int) parseLongHex(portHex, 0);
        try {
            byte[] bytes;
            if (ipv6 && hex.length() == 32) {
                bytes = new byte[16];
                for (int w = 0; w < 4; w++) {
                    for (int b = 0; b < 4; b++) {
                        String h = hex.substring(w * 8 + (3 - b) * 2, w * 8 + (3 - b) * 2 + 2);
                        bytes[w * 4 + b] = (byte) parseLongHex(h, 0);
                    }
                }
                String addr = InetAddress.getByAddress(bytes).getHostAddress();
                return "[" + addr + "]:" + port;
            }
            if (hex.length() == 8) {
                bytes = new byte[4];
                for (int b = 0; b < 4; b++) {
                    String h = hex.substring((3 - b) * 2, (3 - b) * 2 + 2);
                    bytes[b] = (byte) parseLongHex(h, 0);
                }
                String addr = InetAddress.getByAddress(bytes).getHostAddress();
                return addr + ":" + port;
            }
        } catch (Exception ignored) {
        }
        return hexAddressPort + ":" + port;
    }

    public static String decodeState(String hex) {
        long v = parseLongHex(hex, -1);
        if (v < 0) {
            return hex == null ? "" : hex;
        }
        if (v >= 0 && v < STATES.length) {
            return STATES[(int) v];
        }
        return "STATE_" + v;
    }

    private static String[] splitLines(String text) {
        if (text == null || text.isEmpty()) {
            return new String[0];
        }
        return text.split("\\R");
    }

    private List<String> readLines(Path file) {
        byte[] bytes = readBytes(file);
        if (bytes == null || bytes.length == 0) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<String>();
        for (String s : splitLines(new String(bytes, StandardCharsets.UTF_8))) {
            if (s.trim().length() > 0) {
                out.add(s);
            }
        }
        return out;
    }

    private static byte[] readBytes(Path file) {
        try {
            if (Files.isReadable(file)) {
                return Files.readAllBytes(file);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static long parseLong(String s, long fallback) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static long parseLongHex(String s, long fallback) {
        try {
            return Long.parseLong(s, 16);
        } catch (Exception e) {
            return fallback;
        }
    }
}
