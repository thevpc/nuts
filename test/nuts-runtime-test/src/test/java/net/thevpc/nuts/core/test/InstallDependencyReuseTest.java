package net.thevpc.nuts.core.test;

import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.command.NInstall;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.runtime.standalone.repository.impl.main.NInstallLogAction;
import net.thevpc.nuts.runtime.standalone.repository.impl.main.NInstalledRepository;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstallDependencyReuseTest {
    @Test
    void reusesInstalledDependencyAndTracksEachConsumer(@TempDir Path repository) throws IOException {
        writeArtifact(repository, "shared", "");
        String dependency = "<dependencies><dependency><groupId>test.install</groupId>"
                + "<artifactId>shared</artifactId><version>1.0</version></dependency></dependencies>";
        writeArtifact(repository, "first", dependency);
        writeArtifact(repository, "second", dependency);

        NWorkspace workspace = TestUtils.openNewMinTestWorkspace("--offline");
        workspace.addRepository("reuse-test=maven@" + repository);
        NInstalledRepository installed = NWorkspaceExt.of().getInstalledRepository();
        NId shared = NId.get("test.install:shared#1.0").get();
        NId first = NId.get("test.install:first#1.0").get();
        NId second = NId.get("test.install:second#1.0").get();

        NInstall.of(shared).run();
        long initialDeploys = countActions(installed, shared, NInstallLogAction.DEPLOY);
        assertTrue(initialDeploys > 0);

        NInstall.of(first).run();
        NInstall.of(second).run();
        assertTrue(installed.getInstallStatus(first).isInstalled());
        assertTrue(installed.getInstallStatus(second).isInstalled());
        assertEquals(initialDeploys, countActions(installed, shared, NInstallLogAction.DEPLOY));
        assertEquals(1, countActions(installed, shared, NInstallLogAction.INSTALL));

        installed.unrequire(shared, first, null);
        assertTrue(installed.getInstallStatus(shared).isRequired());
        installed.unrequire(shared, second, null);
        assertFalse(installed.getInstallStatus(shared).isRequired());

        NInstall.of().configure(false, "--reinstall").addId(first).run();
        assertTrue(countActions(installed, shared, NInstallLogAction.DEPLOY) > initialDeploys);
    }

    private static long countActions(NInstalledRepository installed, NId id, NInstallLogAction action) {
        return installed.findLog().filter(record -> record.getAction() == action && record.isSucceeded()
                && id.shortName().equals(record.getId().shortName())).count();
    }

    private static void writeArtifact(Path repository, String artifactId, String dependencies) throws IOException {
        Path version = Files.createDirectories(repository.resolve("test/install/" + artifactId + "/1.0"));
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>test.install</groupId>"
                + "<artifactId>" + artifactId + "</artifactId><version>1.0</version>" + dependencies + "</project>";
        Files.write(version.resolve(artifactId + "-1.0.pom"), pom.getBytes(StandardCharsets.UTF_8));
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(version.resolve(artifactId + "-1.0.jar")))) {
            jar.finish();
        }
    }
}
