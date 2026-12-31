package net.thevpc.nuts.core.test;

import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.command.NExecutionException;
import net.thevpc.nuts.core.test.utils.TestUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;

/**
 * NExec.detach: start the process and return at once, leaving it running.
 */
public class ExecDetachTest {

    @BeforeAll
    static void init() {
        TestUtils.openNewMinTestWorkspace();
        Assumptions.assumeTrue(new File("/bin/sh").exists(), "needs a posix shell");
    }

    @Test
    public void detachedCommandIsStartedAndNotWaitedFor() throws Exception {
        File marker = File.createTempFile("nuts-detach", ".txt");
        Assertions.assertTrue(marker.delete());
        long t0 = System.nanoTime();
        int code = NExec.of("sh", "-c", "sleep 1.5; echo done > " + marker.getAbsolutePath())
                .system().detach(true).failFast(true).run().exitCode();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Assertions.assertEquals(0, code);
        Assertions.assertTrue(ms < 1200, "detach waited for the process: " + ms + " ms");
        Assertions.assertFalse(marker.exists(), "the process had not run yet");
        // the process is still alive and finishes on its own
        long end = System.currentTimeMillis() + 6000;
        while (!marker.exists() && System.currentTimeMillis() < end) {
            Thread.sleep(50);
        }
        Assertions.assertTrue(marker.exists(), "the detached process never completed");
        Assertions.assertEquals("done", new String(Files.readAllBytes(marker.toPath())).trim());
        marker.delete();
    }

    @Test
    public void withoutDetachTheCommandIsAwaited() throws Exception {
        File marker = File.createTempFile("nuts-nodetach", ".txt");
        Assertions.assertTrue(marker.delete());
        int code = NExec.of("sh", "-c", "sleep 0.5; echo done > " + marker.getAbsolutePath())
                .system().failFast(true).run().exitCode();
        Assertions.assertEquals(0, code);
        Assertions.assertTrue(marker.exists(), "the command was not awaited");
        marker.delete();
    }

    @Test
    public void detachCannotServeAGrabbedStream() {
        // with failFast the error is thrown ...
        NExecutionException ex = Assertions.assertThrows(NExecutionException.class, () ->
                NExec.of("sh", "-c", "echo hi").system().detach(true).failFast(true).grabOut().run());
        Assertions.assertTrue(String.valueOf(ex.getMessage()).contains("detach"), ex.getMessage());
        // ... without it, it is reported as a failed command, and nothing was started
        NExec r = NExec.of("sh", "-c", "echo hi").system().detach(true).grabOut().run();
        Assertions.assertNotEquals(0, r.exitCode());
    }

    @Test
    public void detachFlagIsKeptOnCopy() {
        NExec a = NExec.of("sh", "-c", "true").detach(true);
        Assertions.assertTrue(a.isDetach());
        NExec b = NExec.of().copyFrom(a);
        Assertions.assertTrue(b.isDetach());
        Assertions.assertFalse(NExec.of("sh").isDetach());
    }

    @Test
    public void nohupDetachedCommandIsStartedAndNotWaitedFor() throws Exception {
        File marker = File.createTempFile("nuts-nohup", ".txt");
        Assertions.assertTrue(marker.delete());
        long t0 = System.nanoTime();
        int code = NExec.of("sh", "-c", "sleep 1.5; echo done > " + marker.getAbsolutePath())
                .system().nohup(true).failFast(true).run().exitCode();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Assertions.assertEquals(0, code);
        Assertions.assertTrue(ms < 1200, "nohup waited for the process: " + ms + " ms");
        Assertions.assertFalse(marker.exists(), "the process had not run yet");
        long end = System.currentTimeMillis() + 6000;
        while (!marker.exists() && System.currentTimeMillis() < end) {
            Thread.sleep(50);
        }
        Assertions.assertTrue(marker.exists(), "the nohup process never completed");
        Assertions.assertEquals("done", new String(Files.readAllBytes(marker.toPath())).trim());
        marker.delete();
    }

    @Test
    public void nohupFlagIsKeptOnCopyAndAcceptedByConfigure() {
        NExec a = NExec.of("sh", "-c", "true").nohup(true);
        Assertions.assertTrue(a.isNohup());
        Assertions.assertFalse(a.isDetach());
        NExec b = NExec.of().copyFrom(a);
        Assertions.assertTrue(b.isNohup());
        Assertions.assertFalse(NExec.of("sh").isNohup());
        NExec c = NExec.of().configure(false, "--nohup", "sh", "-c", "true");
        Assertions.assertTrue(c.isNohup());
    }

    @Test
    public void nohupCannotServeAGrabbedStream() {
        NExecutionException ex = Assertions.assertThrows(NExecutionException.class, () ->
                NExec.of("sh", "-c", "echo hi").system().nohup(true).failFast(true).grabOut().run());
        Assertions.assertTrue(String.valueOf(ex.getMessage()).contains("detach"), ex.getMessage());
    }
}
