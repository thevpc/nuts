package net.thevpc.nuts.core.test;

import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.io.NPsInfo;
import net.thevpc.nuts.runtime.standalone.xtra.ps.LinuxProcPsCollector;
import net.thevpc.nuts.runtime.standalone.xtra.ps.LinuxProcessNetworkProbe;
import net.thevpc.nuts.runtime.standalone.xtra.ps.NvidiaProcessGpuMemoryProbe;
import net.thevpc.nuts.runtime.standalone.xtra.ps.PosixPsParser;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Tests for the process-tree and network enhancements added to NPs. */
public class PsEnhancementTest {
    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    @Test
    public void networkProbeParsesSharedAndSingleOwnerSockets() {
        String ss = "State Recv-Q Send-Q Local Address:Port Peer Address:Port Process\n"
                + "ESTAB 0 0 127.0.0.1:30000 127.0.0.1:50950 users:((\"worker\",pid=6476,fd=112))\n"
                + "\t cubic wscale:10,10 rto:207 bytes_sent:4829 bytes_acked:4829 bytes_received:39937 segs_out:161\n"
                + "ESTAB 0 0 192.168.1.112:52372 104.18.3.115:443 users:((\"shared\",pid=100,fd=3),(\"shared\",pid=200,fd=4))\n"
                + "\t cubic wscale:13,10 bytes_sent:101 bytes_received:41\n"
                + "LISTEN 0 0 0.0.0.0:22 0.0.0.0:* users:((\"sshd\",pid=300,fd=3))\n";
        Map<String, long[]> parsed = LinuxProcessNetworkProbe.parse(ss);
        assertArrayEquals(new long[]{39937, 4829}, parsed.get("6476"));
        // shared socket bytes are split equally
        assertArrayEquals(new long[]{20, 50}, parsed.get("100"));
        assertArrayEquals(new long[]{20, 50}, parsed.get("200"));
        assertNull(parsed.get("300"));
    }

    @Test
    public void nvidiaPmonParsesGraphicsAndComputeProcessVram() {
        String pmon = "# gpu         pid   type     sm    mem    enc    dec    jpg    ofa     fb   ccpm    command\n"
                + "# Idx           #    C/G      %      %      %      %      %      %     MB     MB    name\n"
                + "    0       2250     G      -      -      -      -      -      -      4      0    Xorg.bin\n"
                + "    0       2761   C+G      -      -      -      -      -      -      7      0    kwin_wayland\n"
                + "    1       2250     G      -      -      -      -      -      -      2      0    Xorg.bin\n"
                + "    0          -     -      -      -      -      -      -      -      -      -    -\n";
        Map<String, Long> mem = NvidiaProcessGpuMemoryProbe.parse(pmon);
        assertEquals(6L * 1024 * 1024, mem.get("2250"));
        assertEquals(7L * 1024 * 1024, mem.get("2761"));
        assertNull(mem.get("-"));
        assertTrue(mem.size() == 2);
    }

    @Test
    public void linuxCollectorExposesParentPidAndFullCommandLine() {
        Assumptions.assumeTrue(Files.isDirectory(java.nio.file.Paths.get("/proc")));
        List<NPsInfo> list = new LinuxProcPsCollector().collect(false);
        Assumptions.assumeFalse(list.isEmpty());
        NPsInfo current = null;
        String selfPid = java.lang.management.ManagementFactory.getRuntimeMXBean().getName().split("@")[0];
        for (NPsInfo p : list) {
            if (selfPid.equals(p.pid())) {
                current = p;
                break;
            }
        }
        assertNotNull(current, "current process is reported");
        assertFalse(current.parentPid().isEmpty());
        assertTrue(current.residentSetSize() > 0);
        assertTrue(current.time() >= 0);
        assertTrue(list.stream().anyMatch(p -> p.parentPid() != null && !p.parentPid().isEmpty()));
        assertTrue(list.stream().anyMatch(p -> p.cmdLine() != null && p.cmdLine().contains(" ")),
                "full command lines with arguments are kept");
        assertTrue(list.stream().allMatch(p -> p.networkReceivedBytes() == -1 && p.networkSentBytes() == -1),
                "network counters stay unavailable unless requested");
        assertTrue(list.stream().allMatch(p -> p.gpuMemoryBytes() == -1),
                "GPU memory stays unavailable unless requested");
        if (Files.isReadable(java.nio.file.Paths.get("/proc/self/cgroup"))) {
            assertFalse(current.cgroupPath().isEmpty(), "local Linux processes expose cgroup path");
            assertNotNull(current.javaProcess(), "local Java process is identified");
            assertTrue(current.javaProcess().mainClass().contains("PsEnhancementTest")
                            || current.javaProcess().jvmArgs().size() > 0,
                    "Java process metadata is populated");
        }
    }

    @Test
    public void posixParserReadsPpidAndLstartWhenEnabled() {
        String out = "USER PID PPID %CPU %MEM VSZ RSS TT STAT STARTED TIME COMMAND\n"
                + "alice 4321 1 1.5 0.4 12345 6789 ?? S Tue Apr 22 18:03:39 2025 0:05 /opt/bin/worker --port 8080 --verbose\n";
        List<NPsInfo> parsed = new PosixPsParser(true, true).parse(new StringReader(out)).toList();
        assertEquals(1, parsed.size());
        NPsInfo p = parsed.get(0);
        assertEquals("4321", p.pid());
        assertEquals("1", p.parentPid());
        assertEquals("alice", p.user());
        assertEquals("/opt/bin/worker --port 8080 --verbose", p.cmdLine());
        assertNotNull(p.startTime());
        // default compatibility parser still reads legacy `ps aux` columns
        String legacy = "USER PID %CPU %MEM VSZ RSS TTY STAT START TIME COMMAND\n"
                + "root 1 0.0 0.0 23980 16604 ? Ss Apr22 0:05 /usr/lib/systemd/systemd --system\n";
        List<NPsInfo> old = new PosixPsParser().parse(new StringReader(legacy)).toList();
        assertEquals("1", old.get(0).pid());
        assertEquals("/usr/lib/systemd/systemd --system", old.get(0).cmdLine());
    }
}
