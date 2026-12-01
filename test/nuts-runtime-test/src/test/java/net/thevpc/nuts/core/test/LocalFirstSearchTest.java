package net.thevpc.nuts.core.test;

import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.command.NSearch;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.test.utils.TestUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalFirstSearchTest {

    @Test
    void remoteSearchRunsOnlyWhenTheQueryNeedsIt(@TempDir Path repository) throws IOException {
        String id = "test.search:local-artifact#1.0";
        writePom(repository, "local-artifact");
        writePom(repository, "latest-artifact");

        NWorkspace workspace = TestUtils.openNewMinTestWorkspace("--offline", "---recommendations=false");
        workspace.addRepository("local-search-test=maven@" + repository);
        workspace.addRepository("remote-search-test=maven@http://local-first-search.invalid");
        AtomicInteger remoteRequests = new AtomicInteger();
        ProxySelector previous = ProxySelector.getDefault();
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                if ("local-first-search.invalid".equals(uri.getHost())) {
                    remoteRequests.incrementAndGet();
                    return Collections.singletonList(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 9)));
                }
                return previous == null ? Collections.singletonList(Proxy.NO_PROXY) : previous.select(uri);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException failure) {
                if (previous != null && !"local-first-search.invalid".equals(uri.getHost())) {
                    previous.connectFailed(uri, address, failure);
                }
            }
        });
        try {
            List<NId> online = search(id, NFetchStrategy.ONLINE);
            assertFalse(online.isEmpty());
            assertEquals("1.0", online.get(0).version().value());
            assertEquals(0, remoteRequests.get(), "local hit opened a remote repository");

            assertTrue(NSearch.of(id).fetchStrategy(NFetchStrategy.ANYWHERE).sorted(false)
                    .getResultIds().findFirst().isPresent());
            assertEquals(0, remoteRequests.get(), "first result should not open an unused remote repository");

            assertFalse(search(id, NFetchStrategy.ANYWHERE).isEmpty());
            assertTrue(remoteRequests.get() > 0, "anywhere search should still consult remote repositories");

            int beforeLatest = remoteRequests.get();
            assertTrue(NSearch.of("test.search:latest-artifact").fetchStrategy(NFetchStrategy.ANYWHERE)
                    .sorted(false).latest(true).getResultIds().findFirst().isPresent());
            assertTrue(remoteRequests.get() > beforeLatest, "latest anywhere search needs results from both phases");

            int beforeMiss = remoteRequests.get();
            search("test.search:missing-artifact#1.0", NFetchStrategy.ONLINE);
            assertTrue(remoteRequests.get() > beforeMiss, "online search did not fall back after a local miss");
        } finally {
            ProxySelector.setDefault(previous);
        }
    }

    private static void writePom(Path repository, String artifact) throws IOException {
        Path version = Files.createDirectories(repository.resolve("test/search").resolve(artifact).resolve("1.0"));
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>test.search</groupId>"
                + "<artifactId>" + artifact + "</artifactId><version>1.0</version><packaging>pom</packaging></project>";
        Files.write(version.resolve(artifact + "-1.0.pom"), pom.getBytes(StandardCharsets.UTF_8));
    }

    private static List<NId> search(String id, NFetchStrategy strategy) {
        return NSearch.of(id).fetchStrategy(strategy).getResultIds().toList();
    }
}
