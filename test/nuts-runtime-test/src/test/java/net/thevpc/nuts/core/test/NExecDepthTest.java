package net.thevpc.nuts.core.test;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.platform.NEnv;
import net.thevpc.nuts.platform.NOsFamily;
import net.thevpc.nuts.runtime.standalone.executor.system.NExecDepth;
import net.thevpc.nuts.runtime.standalone.executor.system.NExecDepthException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The process-chain counter that stops a launcher which resolves back to itself (measured on a
 * {@code nops} script calling {@code nuts -Ny nops}: 400+ nested JVMs before it was killed).
 *
 * @see NExecDepth
 */
class NExecDepthTest {

    @Test
    void firstChildOfAChainStartsAtZero() {
        Assertions.assertEquals(0, NExecDepth.nextDepth(-1, NExecDepth.DEFAULT_MAX_DEPTH));
    }

    @Test
    void eachGenerationIsOneDeeper() {
        Assertions.assertEquals(7, NExecDepth.nextDepth(6, NExecDepth.DEFAULT_MAX_DEPTH));
    }

    @Test
    void overflowIsRefusedBeforeTheChildExists() {
        NExecDepthException ex = Assertions.assertThrows(NExecDepthException.class,
                () -> NExecDepth.nextDepth(24, 24));
        Assertions.assertEquals(25, ex.getDepth());
        Assertions.assertEquals(24, ex.getMaxDepth());
    }

    @Test
    void aConfiguredCeilingIsDefaultedAndClamped() {
        Assertions.assertEquals(NExecDepth.DEFAULT_MAX_DEPTH, NExecDepth.sanitizeMaxDepth(-5));
        Assertions.assertEquals(NExecDepth.DEFAULT_MAX_DEPTH, NExecDepth.sanitizeMaxDepth(0));
        Assertions.assertEquals(1, NExecDepth.sanitizeMaxDepth(1));
        Assertions.assertEquals(NExecDepth.HARD_MAX_DEPTH, NExecDepth.sanitizeMaxDepth(65));
    }

    @Test
    void aChildReceivesItsDepthAndTheCeiling() {
        Nuts.require();
        Assumptions.assumeTrue(NEnv.of().osFamily() != NOsFamily.WINDOWS);
        String out = NExec.of()
                .command("sh", "-c", "printf '%s/%s' \"$NUTS_EXEC_DEPTH\" \"$NUTS_EXEC_MAX_DEPTH\"")
                .system()
                .failFast(true)
                .grabbedAll()
                .trim();
        Assertions.assertEquals(
                (NExecDepth.currentDepth() + 1) + "/" + NExecDepth.maxDepth(),
                out
        );
    }
}
