package net.thevpc.nuts.core.test;

import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.command.NExecutionType;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.command.NInstall;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.io.NPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class InstalledAppLaunchTest {
    private static final FileTime CACHE_SENTINEL = FileTime.fromMillis(123_456_000);

    @Test
    void launchesLocallyAndReusesClasspathUntilWorkspaceChanges(@TempDir Path repository) throws IOException {
        writeArtifact(repository, "library", "", Library.class, false);
        writeArtifact(repository, "app", "<dependencies><dependency><groupId>test.launch</groupId>"
                + "<artifactId>library</artifactId><version>1.0</version></dependency></dependencies>", App.class, true);
        writeArtifact(repository, "other", "", Library.class, false);

        NWorkspace workspace = TestUtils.openNewMinTestWorkspace("--offline", "---recommendations=false");
        workspace.addRepository("launch-test=maven@" + repository);
        NInstall.of("test.launch:app#1.0").run();

        AtomicInteger requests = new AtomicInteger();
        ProxySelector original = ProxySelector.getDefault();
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                if ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) {
                    requests.incrementAndGet();
                    return Collections.singletonList(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 9)));
                }
                return original == null ? Collections.singletonList(Proxy.NO_PROXY) : original.select(uri);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException failure) {
                if (original != null && !"unavailable.invalid".equals(uri.getHost())) {
                    original.connectFailed(uri, address, failure);
                }
            }
        });
        try {
            workspace.addRepository("unavailable=maven@http://unavailable.invalid");
            int initialRequests = requests.get();
            NSession online = NSession.of().copy().fetchStrategy(NFetchStrategy.ONLINE);
            assertEquals("from library", online.callWith(InstalledAppLaunchTest::runApp));
            Path cacheDirectory = NPath.of(NStoreKey.ofCache(workspace.apiId())).resolve("java-classpaths").toPath().get();
            Path cacheFile;
            try (Stream<Path> files = Files.list(cacheDirectory)) {
                cacheFile = files.findFirst().get();
            }
            Files.setLastModifiedTime(cacheFile, CACHE_SENTINEL);
            assertEquals("from library", online.callWith(InstalledAppLaunchTest::runApp));
            assertEquals(CACHE_SENTINEL, Files.getLastModifiedTime(cacheFile));
            online.runWith(() -> assertEquals(0, NExec.of("test.launch:app#1.0")
                    .executorOptions("--java-version=current").executionType(NExecutionType.EMBEDDED)
                    .failFast(true).run().exitCode()));
            assertEquals(CACHE_SENTINEL, Files.getLastModifiedTime(cacheFile));

            NInstall.of("test.launch:other#1.0").run();
            assertEquals("from library", online.callWith(InstalledAppLaunchTest::runApp));
            assertNotEquals(CACHE_SENTINEL, Files.getLastModifiedTime(cacheFile));
            assertEquals(initialRequests, requests.get());
        } finally {
            ProxySelector.setDefault(original);
        }
    }

    private static String runApp() {
        NExec exec = NExec.of("test.launch:app#1.0").executorOptions("--java-version=current").grabOut().failFast(true);
        assertEquals(0, exec.run().exitCode());
        return exec.grabbedOut().trim();
    }

    private static void writeArtifact(Path repository, String id, String dependencies, Class<?> type, boolean app) throws IOException {
        Path version = Files.createDirectories(repository.resolve("test/launch/" + id + "/1.0"));
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>test.launch</groupId>"
                + "<artifactId>" + id + "</artifactId><version>1.0</version>" + dependencies + "</project>";
        Files.write(version.resolve(id + "-1.0.pom"), pom.getBytes(StandardCharsets.UTF_8));
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (app) {
            manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, type.getName());
        }
        String classFile = type.getName().replace('.', '/') + ".class";
        try (InputStream input = type.getClassLoader().getResourceAsStream(classFile);
             JarOutputStream jar = new JarOutputStream(Files.newOutputStream(version.resolve(id + "-1.0.jar")), manifest)) {
            jar.putNextEntry(new JarEntry(classFile));
            byte[] buffer = new byte[4096];
            for (int read; (read = input.read(buffer)) != -1; ) {
                jar.write(buffer, 0, read);
            }
            jar.closeEntry();
        }
    }

    public static class App {
        public static void main(String[] args) {
            System.out.println(Library.message());
        }
    }

    public static class Library {
        public static String message() {
            return "from library";
        }
    }
}
