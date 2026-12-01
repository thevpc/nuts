package net.thevpc.nuts.core.test;

import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.command.NInstall;
import net.thevpc.nuts.command.NSearch;
import net.thevpc.nuts.command.NUninstall;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.runtime.standalone.repository.impl.main.NInstalledRepository;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Collectors;

class InstalledShortNameIndexTest {

    @Test
    void findsInstalledArtifactsByShortNameAndRebuildsTheIndex(@TempDir Path repository) throws IOException {
        writeArtifact(repository, "test.shortname", "shortapp");
        writeArtifact(repository, "test.othergroup", "shortapp");
        writeArtifact(repository, "test.shortname", "unrelated");
        writeRunnableArtifact(repository, "test.shortname", "cmdapp", BareMain.class);

        NWorkspace workspace = TestUtils.openNewMinTestWorkspace("--offline");
        workspace.addRepository("short-name-index-test=maven@" + repository);
        NInstalledRepository installed = NWorkspaceExt.of().getInstalledRepository();

        NId app = NId.get("test.shortname:shortapp#1.0").get();
        NId other = NId.get("test.othergroup:shortapp#1.0").get();
        NId unrelated = NId.get("test.shortname:unrelated#1.0").get();
        NId cmdApp = NId.get("test.shortname:cmdapp#1.0").get();

        NInstall.of(app, other, unrelated, cmdApp).run();

        Assertions.assertEquals(ids(app, other), shortNames(installed, "shortapp"));
        Assertions.assertTrue(installed.getInstallStatus(app).isInstalled(), "app=" + installed.getInstallStatus(app));
        Assertions.assertTrue(installed.getInstallStatus(other).isInstalled(), "other=" + installed.getInstallStatus(other));

        // a bare name search must resolve an installed id without a remote lookup
        List<NId> found = NSearch.of("shortapp").fetchStrategy(NFetchStrategy.OFFLINE).getResultIds().toList();
        Assertions.assertTrue(found.stream().anyMatch(app::equalsLongId), "missing " + app + " in " + found);

        // bare command execution must resolve the installed id through the index
        NExec exec = NExec.of("cmdapp").executorOptions("--java-version=current").grabOut().failFast(true);
        Assertions.assertEquals(0, exec.run().exitCode());
        Assertions.assertEquals("bare-name-ok", exec.grabbedOut().trim());

        // simulate an existing workspace upgrading to the indexed implementation
        NPath indexFile = NPath.of(NStoreKey.ofConf()).resolve(".short-names-index.json");
        Assertions.assertTrue(indexFile.isRegularFile());
        indexFile.delete();
        Assertions.assertEquals(ids(app, other), shortNames(installed, "shortapp"));

        NUninstall.of().addId(app).run();
        Assertions.assertEquals(ids(other), shortNames(installed, "shortapp"));
    }

    private static Set<String> ids(NId... ids) {
        Set<String> set = new LinkedHashSet<>();
        for (NId id : ids) {
            set.add(id.longId().toString());
        }
        return set;
    }

    private static Set<String> shortNames(NInstalledRepository installed, String name) {
        return installed.searchInstalledIdsByShortName(name).toList().stream()
                .map(x -> x.longId().toString())
                .collect(Collectors.toSet());
    }

    private static void writeArtifact(Path repository, String groupId, String artifactId) throws IOException {
        Path version = createArtifactFolder(repository, groupId, artifactId);
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(version.resolve(artifactId + "-1.0.jar")))) {
            jar.finish();
        }
    }

    private static void writeRunnableArtifact(Path repository, String groupId, String artifactId, Class<?> mainClass) throws IOException {
        Path version = createArtifactFolder(repository, groupId, artifactId);
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass.getName());
        String classFile = mainClass.getName().replace('.', '/') + ".class";
        try (InputStream input = mainClass.getClassLoader().getResourceAsStream(classFile);
             JarOutputStream jar = new JarOutputStream(Files.newOutputStream(version.resolve(artifactId + "-1.0.jar")), manifest)) {
            jar.putNextEntry(new JarEntry(classFile));
            byte[] buffer = new byte[4096];
            for (int read; (read = input.read(buffer)) != -1; ) {
                jar.write(buffer, 0, read);
            }
            jar.closeEntry();
        }
    }

    private static Path createArtifactFolder(Path repository, String groupId, String artifactId) throws IOException {
        Path version = Files.createDirectories(repository.resolve(groupId.replace('.', '/'))
                .resolve(artifactId).resolve("1.0"));
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>" + groupId + "</groupId>"
                + "<artifactId>" + artifactId + "</artifactId><version>1.0</version></project>";
        Files.write(version.resolve(artifactId + "-1.0.pom"), pom.getBytes(StandardCharsets.UTF_8));
        return version;
    }

    public static class BareMain {
        public static void main(String[] args) {
            System.out.println("bare-name-ok");
        }
    }
}
