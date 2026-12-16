package net.thevpc.nuts.runtime.standalone.workspace.cmd.exec;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.cmdline.NCmdLine;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression: rerun options used to be parsed with {@code NLiteral.of(v)} where
 * {@code v} is the whole {@code NArg} (including the option name), so
 * {@code --rerun-max-count=1} failed with "invalid Integer".
 */
class NExecRerunOptionsTest {

    @BeforeAll
    static void init() {
        Nuts.require();
    }

    @Test
    void parsesRerunMaxCountWithEquals() {
        DefaultNExec exec = new DefaultNExec();

        assertTrue(exec.configureFirst(NCmdLine.of(new String[]{"--rerun-max-count=1"})));

        assertEquals(1, exec.multipleRunsMaxCount);
    }

    @Test
    void parsesRerunMaxCountWithSeparateValue() {
        DefaultNExec exec = new DefaultNExec();

        assertTrue(exec.configureFirst(NCmdLine.of(new String[]{"--rerun-max-count", "3"})));

        assertEquals(3, exec.multipleRunsMaxCount);
    }

    @Test
    void parsesRerunTimesAsDurations() {
        DefaultNExec exec = new DefaultNExec();

        assertTrue(exec.configureFirst(NCmdLine.of(new String[]{"--rerun-min-time=5s"})));
        assertEquals(5000, exec.multipleRunsMinTimeMs);

        assertTrue(exec.configureFirst(NCmdLine.of(new String[]{"--rerun-safe-time=2s"})));
        assertEquals(2000, exec.multipleRunsSafeTimeMs);
    }

    @Test
    void parsesCronExpression() {
        DefaultNExec exec = new DefaultNExec();

        assertTrue(exec.configureFirst(NCmdLine.of(new String[]{"--cron=* * * * * *"})));

        assertEquals("* * * * * *", exec.multipleRunsCron);
    }
}
