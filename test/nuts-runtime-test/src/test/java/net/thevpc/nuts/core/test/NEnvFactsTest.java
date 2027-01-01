package net.thevpc.nuts.core.test;

import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.platform.NEnv;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies generic hardware/kernel facts exposed by NEnv. */
class NEnvFactsTest {
    @BeforeAll
    static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    @Test
    void localEnvExposesKernelCpuAndMachineFacts() {
        NEnv env = NEnv.of();
        assertNotNull(env);
        assertNotNull(env.kernelVersion());
        assertFalse(env.kernelVersion().trim().isEmpty());
        assertTrue(env.logicalCores() > 0);
        assertTrue(env.physicalCores() > 0);
        assertNotNull(env.cpuModel());
        assertNotNull(env.hardwareVendor());
        assertNotNull(env.hardwareModel());
        assertNotNull(env.boardName());
        assertNotNull(env.biosVersion());
        assertFalse(env.osDistributionName().trim().isEmpty());
        assertFalse(env.networkInterfaces().isEmpty());
        assertFalse(env.fileSystems().isEmpty());
        assertTrue(env.ram().total() > 0);
        for (net.thevpc.nuts.platform.NFileSystemInfo fs : env.fileSystems()) {
            assertFalse(fs.mountPoint().isEmpty());
            assertTrue(fs.totalBytes() > 0);
        }
    }
}
