package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.io.NExecInput;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Per-process GPU memory on NVIDIA Linux/Windows hosts through
 * {@code nvidia-smi pmon -c 1 -s um}. The pmon table reports the framebuffer
 * usage ({@code fb}, in MiB) for both graphics and compute processes, which
 * {@code --query-compute-apps} misses for display-only owners such as Xorg or
 * desktop compositors. Returns {@code null} when nvidia-smi/pmon is not
 * available, and an empty map when it ran but no process owns GPU memory.
 */
public final class NvidiaProcessGpuMemoryProbe {
    private static final long MIB = 1024L * 1024L;

    private NvidiaProcessGpuMemoryProbe() {
    }

    public static Map<String, Long> sample() {
        try {
            String exe = NWorkspace.of().findSysCommand("nvidia-smi").orNull();
            if (exe == null || exe.trim().isEmpty()) {
                return null;
            }
            NExec exec = NExec.ofSystem(exe, "pmon", "-c", "1", "-s", "um").in(NExecInput.ofNull()).grabOutOnly();
            String out = exec.grabbedOut();
            if (out == null || out.trim().isEmpty()) {
                return null;
            }
            if (!out.contains("# gpu")) {
                return null;
            }
            return parse(out);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Parses pmon output rows. Columns are: gpu, pid, type, sm%, mem%, enc,
     * dec, jpg, ofa, fb-MB, ccpm-MB, command...; memory is summed when a pid
     * appears on more than one GPU.
     */
    public static Map<String, Long> parse(String output) {
        Map<String, Long> result = new LinkedHashMap<String, Long>();
        if (output == null) {
            return result;
        }
        for (String line : output.split("\\R")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            String[] p = t.split("\\s+");
            if (p.length < 10) {
                continue;
            }
            String pid = p[1];
            if (!isDigits(pid)) {
                continue;
            }
            String fb = p[9];
            long mib;
            try {
                mib = Long.parseLong(fb);
            } catch (NumberFormatException e) {
                continue;
            }
            if (mib < 0) {
                continue;
            }
            Long old = result.get(pid);
            long bytes = mib * MIB;
            result.put(pid, old == null ? bytes : old + bytes);
        }
        return result;
    }

    private static boolean isDigits(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
