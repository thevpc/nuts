package net.thevpc.nuts.core.test;

import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.io.NPs;
import net.thevpc.nuts.io.NPsInfo;
import net.thevpc.nuts.runtime.standalone.xtra.ps.LinuxProcPsCollector;
import net.thevpc.nuts.runtime.standalone.xtra.ps.LinuxProcessNetworkProbe;
import net.thevpc.nuts.runtime.standalone.xtra.ps.NvidiaProcessGpuMemoryProbe;
import net.thevpc.nuts.runtime.standalone.xtra.ps.PosixPsParser;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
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
    public void linuxCollectorExposesSchedulingPathsAndDiskIo() {
        Assumptions.assumeTrue(Files.isDirectory(java.nio.file.Paths.get("/proc")));
        List<NPsInfo> list = new LinuxProcPsCollector().collect(false, false, true);
        Assumptions.assumeFalse(list.isEmpty());
        String selfPid = java.lang.management.ManagementFactory.getRuntimeMXBean().getName().split("@")[0];
        NPsInfo current = null;
        for (NPsInfo p : list) {
            if (selfPid.equals(p.pid())) {
                current = p;
                break;
            }
        }
        assertNotNull(current, "current process is reported");
        assertTrue(current.priority() >= 0, "priority is reported");
        assertTrue(current.niceValue() >= 0, "nice value is reported");
        assertTrue(current.threadCount() > 0, "thread count is reported");
        assertFalse(current.executablePath().isEmpty(), "executable path is reported");
        assertFalse(current.workingDirectory().isEmpty(), "working directory is reported");
        if (Files.isReadable(java.nio.file.Paths.get("/proc/self/io"))) {
            assertTrue(current.diskReadBytes() >= 0, "disk read bytes are reported");
            assertTrue(current.diskWriteBytes() >= 0, "disk write bytes are reported");
        }
        // Without includeDiskIo the extra per-process file is not read.
        List<NPsInfo> withoutDisk = new LinuxProcPsCollector().collect(false, false, false);
        for (NPsInfo p : withoutDisk) {
            if (selfPid.equals(p.pid())) {
                assertEquals(-1, p.diskReadBytes());
                assertEquals(-1, p.diskWriteBytes());
                break;
            }
        }
    }

    @Test
    public void processControlActionsThroughNPs() throws Exception {
        Assumptions.assumeTrue(Files.isDirectory(java.nio.file.Paths.get("/proc")));
        Assumptions.assumeTrue(Files.isExecutable(java.nio.file.Paths.get("/bin/sh"))
                || Files.isExecutable(java.nio.file.Paths.get("/usr/bin/sh")), "requires sh");
        Process process = new ProcessBuilder("/bin/sh", "-c", "echo $$; exec sleep 30").start();
        String pid = null;
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));
            pid = reader.readLine();
            assertNotNull(pid);
            pid = pid.trim();
            Thread.sleep(150);
            assertTrue(process.isAlive());
            NPs nps = NPs.of().failFast(false);
            assertTrue(nps.suspendProcess(pid), "suspendProcess succeeds");
            assertTrue(waitForProcState(pid, 'T', 3000), "process enters stopped state");
            assertTrue(process.isAlive(), "suspended process stays alive");
            assertTrue(nps.resumeProcess(pid), "resumeProcess succeeds");
            assertTrue(waitForProcState(pid, 'S', 3000) || waitForProcState(pid, 'R', 3000),
                    "process resumes running/sleeping");
            if (Files.isExecutable(java.nio.file.Paths.get("/usr/bin/renice"))
                    || Files.isExecutable(java.nio.file.Paths.get("/bin/renice"))) {
                assertTrue(nps.setProcessPriority(pid, 10), "setProcessPriority succeeds");
                long deadline = System.currentTimeMillis() + 3000;
                boolean niceSet = false;
                while (System.currentTimeMillis() < deadline) {
                    if (readProcInt(pid, 16) == 10) {
                        niceSet = true;
                        break;
                    }
                    Thread.sleep(40);
                }
                assertTrue(niceSet, "nice value is updated");
            }
            assertTrue(nps.terminateProcess(pid), "terminateProcess succeeds");
            long deadline = System.currentTimeMillis() + 4000;
            while (process.isAlive() && System.currentTimeMillis() < deadline) {
                Thread.sleep(40);
            }
            assertFalse(process.isAlive(), "terminated process exits");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        NPs safe = NPs.of().failFast(false);
        assertFalse(safe.terminateProcess(""));
        assertFalse(safe.suspendProcess("not-a-pid"));
        assertFalse(safe.resumeProcess("not-a-pid"));
        assertFalse(safe.setProcessPriority("not-a-pid", 0));
    }

    private static boolean waitForProcState(String pid, char state, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            String[] tail = procStatTail(pid);
            if (tail != null && tail.length > 0 && !tail[0].isEmpty() && tail[0].charAt(0) == state) {
                return true;
            }
            Thread.sleep(40);
        }
        return false;
    }

    private static String[] procStatTail(String pid) {
        try {
            String stat = new String(Files.readAllBytes(java.nio.file.Paths.get("/proc/" + pid + "/stat")), "UTF-8");
            int r = stat.lastIndexOf(')');
            if (r < 0) {
                return null;
            }
            return stat.substring(r + 1).trim().split("\\s+");
        } catch (Throwable t) {
            return null;
        }
    }

    private static int readProcInt(String pid, int index) {
        String[] tail = procStatTail(pid);
        if (tail == null || tail.length <= index) {
            return Integer.MIN_VALUE;
        }
        try {
            return Integer.parseInt(tail[index]);
        } catch (NumberFormatException e) {
            return Integer.MIN_VALUE;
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
