package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.io.NProcessSocket;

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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Collects system-wide Linux TCP/UDP sockets and maps inodes to visible owning processes. */
public final class LinuxNetworkSocketsCollector {
    private final Path procRoot;

    public LinuxNetworkSocketsCollector() {
        this(Paths.get("/proc"));
    }

    public LinuxNetworkSocketsCollector(Path procRoot) {
        this.procRoot = procRoot;
    }

    public List<NProcessSocket> collect() {
        if (procRoot == null) {
            return Collections.emptyList();
        }
        Path net = procRoot.resolve("net");
        List<RawSocket> raw = new ArrayList<RawSocket>();
        readTable(net.resolve("tcp"), "TCP", raw);
        readTable(net.resolve("tcp6"), "TCP6", raw);
        readTable(net.resolve("udp"), "UDP", raw);
        readTable(net.resolve("udp6"), "UDP6", raw);
        if (raw.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> wantedInodes = new HashSet<String>();
        for (RawSocket s : raw) {
            if (!s.inode.isEmpty()) {
                wantedInodes.add(s.inode);
            }
        }
        Map<String, Owner> owners = mapOwners(wantedInodes);
        List<NProcessSocket> out = new ArrayList<NProcessSocket>(raw.size());
        for (RawSocket s : raw) {
            Owner o = owners.get(s.inode);
            String state = s.state;
            if (s.protocol.startsWith("UDP") && "CLOSE".equals(state)) {
                state = s.remote.endsWith(":0") ? "LISTEN" : "ESTABLISHED";
            }
            out.add(new NProcessSocket(s.protocol, s.local, s.remote, state, s.inode,
                    o == null ? "" : o.pid, o == null ? "" : o.name));
        }
        Collections.sort(out, new Comparator<NProcessSocket>() {
            @Override
            public int compare(NProcessSocket a, NProcessSocket b) {
                int c = Boolean.compare(b.listening(), a.listening());
                if (c != 0) return c;
                c = a.protocol().compareTo(b.protocol());
                if (c != 0) return c;
                c = a.localAddress().compareTo(b.localAddress());
                if (c != 0) return c;
                c = a.remoteAddress().compareTo(b.remoteAddress());
                if (c != 0) return c;
                return a.processId().compareTo(b.processId());
            }
        });
        return out;
    }

    private void readTable(Path file, String protocol, List<RawSocket> out) {
        if (!Files.isReadable(file)) {
            return;
        }
        try {
            String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            for (String line : text.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("sl")) {
                    continue;
                }
                String[] p = trimmed.split("\\s+");
                if (p.length < 10) {
                    continue;
                }
                boolean ipv6 = protocol.endsWith("6");
                String local = LinuxProcessDetailsCollector.decodeEndpoint(p[1], ipv6);
                String remote = LinuxProcessDetailsCollector.decodeEndpoint(p[2], ipv6);
                String state = LinuxProcessDetailsCollector.decodeState(p[3]);
                String inode = p[9];
                out.add(new RawSocket(protocol, local, remote, state, inode));
            }
        } catch (Exception ignored) {
        }
    }

    private Map<String, Owner> mapOwners(Set<String> wantedInodes) {
        Map<String, Owner> owners = new HashMap<String, Owner>();
        if (wantedInodes.isEmpty()) {
            return owners;
        }
        List<Path> pids = new ArrayList<Path>();
        try {
            DirectoryStream<Path> ds = Files.newDirectoryStream(procRoot);
            try {
                for (Path p : ds) {
                    String name = p.getFileName().toString();
                    if (isNumeric(name)) {
                        pids.add(p);
                    }
                }
            } finally {
                ds.close();
            }
        } catch (IOException ignored) {
            return owners;
        }
        Collections.sort(pids, new Comparator<Path>() {
            @Override
            public int compare(Path a, Path b) {
                long x = parseLong(a.getFileName().toString(), Long.MAX_VALUE);
                long y = parseLong(b.getFileName().toString(), Long.MAX_VALUE);
                return Long.compare(x, y);
            }
        });
        for (Path pidDir : pids) {
            Path fd = pidDir.resolve("fd");
            if (!Files.isDirectory(fd)) {
                continue;
            }
            String pid = pidDir.getFileName().toString();
            String comm = null;
            try {
                DirectoryStream<Path> ds = Files.newDirectoryStream(fd);
                try {
                    for (Path f : ds) {
                        String target;
                        try {
                            target = Files.readSymbolicLink(f).toString();
                        } catch (Exception e) {
                            continue;
                        }
                        if (!target.startsWith("socket:[") || !target.endsWith("]")) {
                            continue;
                        }
                        String inode = target.substring("socket:[".length(), target.length() - 1);
                        if (!wantedInodes.contains(inode) || owners.containsKey(inode)) {
                            continue;
                        }
                        if (comm == null) {
                            comm = LinuxProcessDetailsCollector.readComm(pidDir, pid);
                        }
                        owners.put(inode, new Owner(pid, comm));
                    }
                } finally {
                    ds.close();
                }
            } catch (IOException ignored) {
            }
        }
        return owners;
    }

    private static boolean isNumeric(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static long parseLong(String s, long fallback) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static final class RawSocket {
        final String protocol;
        final String local;
        final String remote;
        final String state;
        final String inode;

        RawSocket(String protocol, String local, String remote, String state, String inode) {
            this.protocol = protocol;
            this.local = local;
            this.remote = remote;
            this.state = state;
            this.inode = inode;
        }
    }

    private static final class Owner {
        final String pid;
        final String name;

        Owner(String pid, String name) {
            this.pid = pid;
            this.name = name;
        }
    }
}
