package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.io.NExecInput;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Best-effort attribution of TCP socket byte counters to processes on Linux.
 * {@code ss -tinp} exposes per-socket {@code bytes_sent}/{@code bytes_received}
 * and owning pids without root for the caller's processes. The helper returns
 * {@code null} when {@code ss} is missing or fails, and an empty map when it
 * ran successfully but no attributable sockets were present.
 */
public final class LinuxProcessNetworkProbe {
    private static final Pattern PID = Pattern.compile("pid=(\\d+)");
    private static final Pattern SENT = Pattern.compile("bytes_sent:(\\d+)");
    private static final Pattern RECEIVED = Pattern.compile("bytes_received:(\\d+)");

    private LinuxProcessNetworkProbe() {
    }

    public static Map<String, long[]> sample() {
        try {
            String ss = NWorkspace.of().findSysCommand("ss").orNull();
            if (ss == null || ss.trim().isEmpty()) {
                return null;
            }
            NExec exec = NExec.ofSystem(ss, "-tinp").in(NExecInput.ofNull()).grabOutOnly();
            String out = exec.grabbedOut();
            if (out == null || out.trim().isEmpty()) {
                return null;
            }
            return parse(out);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Parses {@code ss -tinp} output. Each socket header line carries the
     * {@code users:(("name",pid=N,fd=M),...)} list; the following TCP info line
     * carries byte counters. Shared sockets are split equally between owners.
     */
    public static Map<String, long[]> parse(String output) {
        Map<String, long[]> result = new LinkedHashMap<String, long[]>();
        if (output == null) {
            return result;
        }
        List<String> pendingPids = new ArrayList<String>();
        for (String line : output.split("\\R")) {
            if (line.trim().isEmpty()) {
                continue;
            }
            if (line.contains("users:(")) {
                pendingPids.clear();
                Matcher pm = PID.matcher(line);
                while (pm.find()) {
                    pendingPids.add(pm.group(1));
                }
            }
            boolean hasSent = line.contains("bytes_sent:");
            boolean hasRecv = line.contains("bytes_received:");
            if (hasSent || hasRecv) {
                long sent = hasSent ? parseCounter(SENT, line) : 0;
                long recv = hasRecv ? parseCounter(RECEIVED, line) : 0;
                if (!pendingPids.isEmpty() && (hasSent || hasRecv)) {
                    int n = pendingPids.size();
                    long shareSent = sent / n;
                    long shareRecv = recv / n;
                    for (String pid : pendingPids) {
                        long[] v = result.get(pid);
                        if (v == null) {
                            v = new long[2];
                            result.put(pid, v);
                        }
                        v[0] += shareRecv;
                        v[1] += shareSent;
                    }
                }
                pendingPids.clear();
            }
        }
        return result;
    }

    private static long parseCounter(Pattern pattern, String line) {
        Matcher m = pattern.matcher(line);
        if (!m.find()) {
            return 0;
        }
        try {
            return Long.parseLong(m.group(1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
