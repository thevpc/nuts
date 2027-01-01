package net.thevpc.nuts.core.test;

import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.io.NProcessDetails;
import net.thevpc.nuts.io.NProcessMemoryMap;
import net.thevpc.nuts.io.NProcessOpenFile;
import net.thevpc.nuts.io.NProcessSocket;
import net.thevpc.nuts.runtime.standalone.xtra.ps.DefaultNPs;
import net.thevpc.nuts.runtime.standalone.xtra.ps.LinuxNetworkSocketsCollector;
import net.thevpc.nuts.runtime.standalone.xtra.ps.LinuxProcessDetailsCollector;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Tests for on-demand process inspection (open files, maps, sockets, environment). */
public class ProcessDetailsTest {
    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    @Test
    public void fixtureProcCollectorParsesOpenFilesMapsSocketsAndEnv(@TempDir Path tmp) throws Exception {
        Path proc = tmp.resolve("proc");
        Path pid = proc.resolve("123");
        Path fd = pid.resolve("fd");
        Files.createDirectories(fd);
        Files.createSymbolicLink(fd.resolve("5"), Paths.get("pipe:[99]"));
        Files.createSymbolicLink(fd.resolve("3"), Paths.get("/tmp/example.txt"));
        Files.createSymbolicLink(fd.resolve("4"), Paths.get("socket:[12345]"));
        Files.write(pid.resolve("maps"),
                ("7f0000000000-7f0000001000 r-xp 00000000 08:01 1234 /usr/bin/example\n"
                        + "7f0000001000-7f0000002000 rw-p 00000000 00:00 0 [heap]\n")
                        .getBytes(StandardCharsets.UTF_8));
        Files.write(pid.resolve("environ"),
                "PATH=/usr/bin\0HOME=/root\0EMPTY=\0".getBytes(StandardCharsets.UTF_8));
        Path net = pid.resolve("net");
        Files.createDirectories(net);
        Files.write(net.resolve("tcp"),
                ("  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n"
                        + "   0: 0100007F:1F90 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 12345 1 0 100 0 0 10 0\n"
                        + "   1: 0100007F:9999 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 99999 1 0 100 0 0 10 0\n")
                        .getBytes(StandardCharsets.UTF_8));

        NProcessDetails d = new LinuxProcessDetailsCollector(proc).collect("123");
        assertTrue(d.available());
        assertEquals("123", d.processId());
        assertEquals(3, d.openFiles().size());
        assertEquals("3", d.openFiles().get(0).fd());
        assertEquals("file", d.openFiles().get(0).kind());
        assertEquals("/tmp/example.txt", d.openFiles().get(0).target());
        assertEquals("socket", d.openFiles().get(1).kind());
        assertEquals("pipe", d.openFiles().get(2).kind());

        assertEquals(2, d.memoryMaps().size());
        NProcessMemoryMap first = d.memoryMaps().get(0);
        assertEquals("7f0000000000-7f0000001000", first.address());
        assertEquals("r-xp", first.permissions());
        assertTrue(first.executable());
        assertFalse(first.writable());
        assertEquals("/usr/bin/example", first.path());
        assertEquals("[heap]", d.memoryMaps().get(1).path());

        Map<String, String> env = d.environment();
        assertEquals("/usr/bin", env.get("PATH"));
        assertEquals("/root", env.get("HOME"));
        assertEquals("", env.get("EMPTY"));

        assertEquals(1, d.sockets().size());
        NProcessSocket s = d.sockets().get(0);
        assertEquals("TCP", s.protocol());
        assertEquals("127.0.0.1:8080", s.localAddress());
        assertEquals("0.0.0.0:0", s.remoteAddress());
        assertEquals("LISTEN", s.state());
        assertTrue(s.listening());
        assertEquals("12345", s.inode());
    }

    @Test
    public void decodesAddressesStatesAndHandlesMissingProcess() {
        assertEquals("127.0.0.1:8080", LinuxProcessDetailsCollector.decodeEndpoint("0100007F:1F90", false));
        String v6 = LinuxProcessDetailsCollector.decodeEndpoint("00000000000000000000000001000000:0050", true);
        assertTrue(v6.startsWith("["), v6);
        assertTrue(v6.endsWith("]:80"), v6);
        assertEquals("ESTABLISHED", LinuxProcessDetailsCollector.decodeState("01"));
        assertEquals("LISTEN", LinuxProcessDetailsCollector.decodeState("0A"));
        assertEquals("TIME_WAIT", LinuxProcessDetailsCollector.decodeState("06"));

        NProcessDetails missing = new LinuxProcessDetailsCollector().collect("does-not-exist-pid");
        assertFalse(missing.available());
        assertTrue(missing.openFiles().isEmpty());
        assertTrue(missing.memoryMaps().isEmpty());
        assertTrue(missing.sockets().isEmpty());
        assertTrue(missing.environment().isEmpty());
        assertFalse(new DefaultNPs().processDetails("not-a-pid").available());
    }

    @Test
    public void defaultNPsReadsCurrentLinuxProcessDetails() {
        Assumptions.assumeTrue(Files.isDirectory(Paths.get("/proc/self/fd")), "requires Linux /proc");
        String selfPid = java.lang.management.ManagementFactory.getRuntimeMXBean().getName().split("@")[0];
        NProcessDetails d = new DefaultNPs().processDetails(selfPid);
        assertTrue(d.available(), "current process details are readable");
        assertFalse(d.openFiles().isEmpty(), "open file descriptors are listed");
        assertFalse(d.memoryMaps().isEmpty(), "memory maps are listed");
        assertFalse(d.environment().isEmpty(), "environment variables are listed");
        assertNotNull(new NProcessOpenFile("1", "/tmp/x").toString());
        assertNotNull(new NProcessSocket("TCP", "127.0.0.1:1", "127.0.0.1:2", "ESTABLISHED", "1").toString());
    }

    @Test
    public void systemNetworkSocketsMapsOwnersAndDecodesEndpoints(@TempDir Path tmp) throws Exception {
        Path proc = tmp.resolve("proc");
        Path net = proc.resolve("net");
        Files.createDirectories(net);
        Files.write(net.resolve("tcp"),
                ("  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n"
                        + "   0: 0100007F:1F90 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 12345 1 0 100 0 0 10 0\n"
                        + "   1: 0100007F:9999 0200007F:01BB 01 00000000:00000000 00:00000000 00000000  1000        0 99999 1 0 100 0 0 10 0\n")
                        .getBytes(StandardCharsets.UTF_8));
        Path pidDir = proc.resolve("123");
        Path fd = pidDir.resolve("fd");
        Files.createDirectories(fd);
        Files.write(pidDir.resolve("comm"), "worker\n".getBytes(StandardCharsets.UTF_8));
        Files.createSymbolicLink(fd.resolve("4"), Paths.get("socket:[12345]"));

        List<NProcessSocket> sockets = new LinuxNetworkSocketsCollector(proc).collect();
        assertEquals(2, sockets.size());
        NProcessSocket first = sockets.get(0);
        assertTrue(first.listening(), "listening sockets sort first");
        assertEquals("TCP", first.protocol());
        assertEquals("127.0.0.1:8080", first.localAddress());
        assertEquals("0.0.0.0:0", first.remoteAddress());
        assertEquals("LISTEN", first.state());
        assertEquals("12345", first.inode());
        assertEquals("123", first.processId());
        assertEquals("worker", first.processName());
        assertEquals("123", "123".equals(first.processId()) ? "123" : first.processId());

        NProcessSocket second = sockets.get(1);
        assertFalse(second.listening());
        assertEquals("127.0.0.1:39321", second.localAddress());
        assertEquals("127.0.0.2:443", second.remoteAddress());
        assertEquals("ESTABLISHED", second.state());
        assertEquals("", second.processId(), "unowned socket is still listed");
        assertEquals("", second.processName());
        assertTrue(new LinuxNetworkSocketsCollector(proc.resolve("missing")).collect().isEmpty());
    }
}
