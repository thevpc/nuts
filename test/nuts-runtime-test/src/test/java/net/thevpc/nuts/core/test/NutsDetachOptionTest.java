package net.thevpc.nuts.core.test;

import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.boot.NBootOptionsInfo;
import net.thevpc.nuts.boot.internal.cmdline.NBootWorkspaceCmdLineFormatter;
import net.thevpc.nuts.boot.internal.cmdline.NBootWorkspaceCmdLineParser;
import net.thevpc.nuts.boot.internal.cmdline.NBootWorkspaceOptionsConfig;
import net.thevpc.nuts.core.NWorkspaceCmdLineParser;
import net.thevpc.nuts.core.NWorkspaceOptions;
import net.thevpc.nuts.core.NWorkspaceOptionsBuilder;
import net.thevpc.nuts.core.NWorkspaceOptionsConfig;
import net.thevpc.nuts.core.test.utils.TestUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Standard {@code --detach} and {@code --nohup} Nuts options:
 * parsing, option builders and version-gated command-line rebuild (1.2.0+ only).
 */
public class NutsDetachOptionTest {

    @BeforeAll
    static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    private static Set<String> args(String[] values) {
        return new HashSet<>(Arrays.asList(values));
    }

    private static NBootOptionsInfo parseBoot(String... args) {
        NBootOptionsInfo o = new NBootOptionsInfo();
        NBootWorkspaceCmdLineParser.denullProperties(o);
        NBootWorkspaceCmdLineParser.parseNutsArguments(args, o);
        return o;
    }

    private static NWorkspaceOptionsBuilder parseWorkspace(String... args) {
        NWorkspaceOptionsBuilder o = NWorkspaceOptionsBuilder.of();
        NWorkspaceCmdLineParser.parseNutsArguments(args, o);
        return o;
    }

    private static Set<String> bootCmdLine(NBootOptionsInfo o, String apiVersion) {
        NBootWorkspaceOptionsConfig cfg = new NBootWorkspaceOptionsConfig()
                .setApiVersion(apiVersion)
                .setCompact(true);
        return args(new NBootWorkspaceCmdLineFormatter(cfg, o).toCmdLine().toStringArray());
    }

    private static Set<String> workspaceCmdLine(NWorkspaceOptions o, String apiVersion) {
        NWorkspaceOptionsConfig cfg = new NWorkspaceOptionsConfig()
                .apiVersion(NVersion.get(apiVersion).get())
                .compact(true);
        return args(o.toCmdLine(cfg).toStringArray());
    }

    @Test
    public void bootParserReadsStandardDetachAndNohup() {
        NBootOptionsInfo o = parseBoot("--detach", "--nohup", "sh", "-c", "echo hi");
        Assertions.assertEquals(Boolean.TRUE, o.detach());
        Assertions.assertEquals(Boolean.TRUE, o.nohup());
        Assertions.assertEquals(Arrays.asList("sh", "-c", "echo hi"), o.applicationArguments());

        NBootOptionsInfo off = parseBoot("--!detach", "--nohup=false", "echo");
        Assertions.assertEquals(Boolean.FALSE, off.detach());
        Assertions.assertEquals(Boolean.FALSE, off.nohup());
    }

    @Test
    public void workspaceOptionsBuilderAndParserKeepDetachAndNohup() {
        NWorkspaceOptionsBuilder parsed = parseWorkspace("--detach", "--nohup", "echo");
        Assertions.assertEquals(Boolean.TRUE, parsed.detach().orNull());
        Assertions.assertEquals(Boolean.TRUE, parsed.nohup().orNull());

        NWorkspaceOptionsBuilder off = parseWorkspace("--!detach", "--nohup=false", "echo");
        Assertions.assertEquals(Boolean.FALSE, off.detach().orNull());
        Assertions.assertEquals(Boolean.FALSE, off.nohup().orNull());

        NWorkspaceOptions built = NWorkspaceOptionsBuilder.of().detach(true).nohup(true).build();
        Assertions.assertEquals(Boolean.TRUE, built.detach().orNull());
        Assertions.assertEquals(Boolean.TRUE, built.nohup().orNull());
        NBootOptionsInfo asBoot = built.toBootOptionsInfo();
        Assertions.assertEquals(Boolean.TRUE, asBoot.detach());
        Assertions.assertEquals(Boolean.TRUE, asBoot.nohup());
    }

    @Test
    public void bootCommandLineRebuildIsGatedTo120() {
        NBootOptionsInfo on = parseBoot("--detach", "--nohup", "echo", "hi");
        Set<String> v120 = bootCmdLine(on, "1.2.0");
        Assertions.assertTrue(v120.contains("--detach"), v120.toString());
        Assertions.assertTrue(v120.contains("--nohup"), v120.toString());

        Set<String> v110 = bootCmdLine(on, "1.1.0");
        Assertions.assertFalse(v110.contains("--detach"), v110.toString());
        Assertions.assertFalse(v110.contains("--nohup"), v110.toString());

        NBootOptionsInfo off = parseBoot("--!detach", "--!nohup", "echo", "hi");
        Set<String> off120 = bootCmdLine(off, "1.2.0");
        Assertions.assertTrue(off120.contains("--!detach"), off120.toString());
        Assertions.assertTrue(off120.contains("--!nohup"), off120.toString());
        Set<String> off110 = bootCmdLine(off, "1.1.0");
        Assertions.assertFalse(off110.contains("--!detach"), off110.toString());
        Assertions.assertFalse(off110.contains("--!nohup"), off110.toString());
    }

    @Test
    public void workspaceCommandLineRebuildIsGatedTo120() {
        NWorkspaceOptions on = NWorkspaceOptionsBuilder.of()
                .detach(true).nohup(true).applicationArguments(Arrays.asList("echo", "hi")).build();
        Set<String> v120 = workspaceCmdLine(on, "1.2.0");
        Assertions.assertTrue(v120.contains("--detach"), v120.toString());
        Assertions.assertTrue(v120.contains("--nohup"), v120.toString());

        Set<String> v110 = workspaceCmdLine(on, "1.1.0");
        Assertions.assertFalse(v110.contains("--detach"), v110.toString());
        Assertions.assertFalse(v110.contains("--nohup"), v110.toString());

        NWorkspaceOptions off = NWorkspaceOptionsBuilder.of()
                .detach(false).nohup(false).applicationArguments(Arrays.asList("echo", "hi")).build();
        Set<String> off120 = workspaceCmdLine(off, "1.2.0");
        Assertions.assertTrue(off120.contains("--!detach"), off120.toString());
        Assertions.assertTrue(off120.contains("--!nohup"), off120.toString());
        Set<String> off110 = workspaceCmdLine(off, "1.1.0");
        Assertions.assertFalse(off110.contains("--!detach"), off110.toString());
        Assertions.assertFalse(off110.contains("--!nohup"), off110.toString());
    }
}
