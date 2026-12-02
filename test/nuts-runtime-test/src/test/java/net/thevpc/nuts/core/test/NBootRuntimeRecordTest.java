package net.thevpc.nuts.core.test;

import net.thevpc.nuts.boot.NBootArtifact;
import net.thevpc.nuts.boot.NBootDescriptor;
import net.thevpc.nuts.boot.NBootOptionsInfo;
import net.thevpc.nuts.boot.internal.util.NBootRuntimeRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class NBootRuntimeRecordTest {
    private static final String API = "1.2.0";
    private static final String RUNTIME = "net.thevpc.nuts:nuts-runtime#1.2.0.0";

    @TempDir
    Path workspace;

    @Test
    void roundTripsOrderedWorkspaceAndExternalPaths() throws IOException {
        Path runtime = Files.write(workspace.resolve("runtime with spaces.jar"), new byte[]{1});
        Path external = Files.createTempFile("nuts-runtime-dependency-", ".jar");
        try {
            Files.write(external, new byte[]{1});
            NBootRuntimeRecord.save(workspace, new NBootOptionsInfo().apiVersion(API).runtimeId(RUNTIME)
                    .runtimeBootDescriptor(new NBootDescriptor().id(RUNTIME))
                    .runtimeBootArtifacts(Arrays.asList(
                            new NBootArtifact(RUNTIME, runtime.toUri().toURL(), false),
                            new NBootArtifact("some:dependency#1", external.toUri().toURL(), false))), null, null);

            String contents = new String(Files.readAllBytes(workspace.resolve("nuts-runtime-boot.tson")), StandardCharsets.UTF_8);
            assertTrue(contents.contains("jar.0.path:\"runtime with spaces.jar\""));
            NBootOptionsInfo restored = new NBootOptionsInfo();
            assertTrue(NBootRuntimeRecord.load(workspace, API, restored));
            assertEquals(runtime.toUri().toURL(), restored.runtimeBootArtifacts().get(0).url());
            assertEquals(external.toUri().toURL(), restored.runtimeBootArtifacts().get(1).url());
            NBootRuntimeRecord.checkArtifacts(restored.runtimeBootArtifacts());
            Files.delete(runtime);
            assertThrows(IOException.class, () -> NBootRuntimeRecord.checkArtifacts(restored.runtimeBootArtifacts()));
            assertFalse(NBootRuntimeRecord.load(workspace, "other-api", new NBootOptionsInfo()));
            assertFalse(NBootRuntimeRecord.load(workspace, API, new NBootOptionsInfo().runtimeId("different:runtime#2")));
        } finally {
            Files.deleteIfExists(external);
        }
    }

    @Test
    void rejectsInvalidSyntaxWithoutChangingOptions() throws IOException {
        Files.write(workspace.resolve("nuts-runtime-boot.tson"), Arrays.asList(
                "api.version:\"" + API + "\"", "runtime.id=\"" + RUNTIME + "\""), StandardCharsets.UTF_8);
        NBootOptionsInfo options = new NBootOptionsInfo();
        assertFalse(NBootRuntimeRecord.load(workspace, API, options));
        assertNull(options.runtimeId());
        assertTrue(options.runtimeBootArtifacts().isEmpty());
    }
}
