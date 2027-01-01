package net.thevpc.nuts.core.test;

import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.reflect.NScorableContext;
import net.thevpc.nuts.runtime.standalone.security.OsKeychainAuthenticationAgent;
import net.thevpc.nuts.runtime.standalone.security.OsKeychainAuthenticationAgentScorer;
import net.thevpc.nuts.security.NSecureString;
import net.thevpc.nuts.security.NSecureToken;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

public class OsKeychainAuthenticationAgentTest {
    @BeforeAll
    public static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    @Test
    public void testSecretToolBackend() throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"));
        Path dir = Files.createTempDirectory("nuts-keychain-test-");
        Path store = dir.resolve("store");
        Files.createDirectories(store);
        Path script = dir.resolve("secret-tool");
        String content = "#!/bin/sh\n"
                + "DIR='" + store.toAbsolutePath().toString().replace("'", "'\\''") + "'\n"
                + "case \"$1\" in\n"
                + "  store) cat > \"$DIR/$7\" ;;\n"
                + "  lookup) if [ -f \"$DIR/$5\" ]; then cat \"$DIR/$5\"; else exit 1; fi ;;\n"
                + "  clear) rm -f \"$DIR/$5\" ;;\n"
                + "  *) exit 2 ;;\n"
                + "esac\n";
        Files.write(script, content.getBytes(StandardCharsets.UTF_8));
        assertTrue(script.toFile().setExecutable(true));
        String oldBackend = System.getProperty("nuts.keychain.backend");
        String oldCommand = System.getProperty("nuts.keychain.command");
        try {
            System.setProperty("nuts.keychain.backend", "secret-tool");
            System.setProperty("nuts.keychain.command", script.toAbsolutePath().toString());
            OsKeychainAuthenticationAgent agent = new OsKeychainAuthenticationAgent();
            assertTrue(OsKeychainAuthenticationAgent.isAvailable());
            assertEquals("secret-tool", OsKeychainAuthenticationAgent.backendName());
            assertTrue(new OsKeychainAuthenticationAgentScorer().getScore(NScorableContext.of()) > 0);
            Function<String, String> env = new Function<String, String>() {
                @Override
                public String apply(String s) {
                    return null;
                }
            };
            NSecureToken token;
            try (NSecureString secret = NSecureString.ofSecure("s3cr3t-value".toCharArray())) {
                token = agent.addSecret(secret, env);
            }
            assertEquals(OsKeychainAuthenticationAgent.AGENT_ID, token.agentId());
            final String[] got = new String[1];
            agent.withSecret(token, (id, secretm, e) -> {
                got[0] = secretm.callWithContent(c -> new String(c));
                return null;
            }, env);
            assertEquals("s3cr3t-value", got[0]);
            try (NSecureString good = NSecureString.ofSecure("s3cr3t-value".toCharArray())) {
                assertTrue(agent.verify(token, good, env));
            }
            try (NSecureString bad = NSecureString.ofSecure("wrong".toCharArray())) {
                assertFalse(agent.verify(token, bad, env));
            }
            NSecureToken oneWay;
            try (NSecureString pw = NSecureString.ofSecure("password-1".toCharArray())) {
                oneWay = agent.addOneWayCredential(pw, env);
            }
            try (NSecureString good = NSecureString.ofSecure("password-1".toCharArray())) {
                assertTrue(agent.verify(oneWay, good, env));
            }
            try (NSecureString bad = NSecureString.ofSecure("password-2".toCharArray())) {
                assertFalse(agent.verify(oneWay, bad, env));
            }
            assertTrue(agent.removeCredentials(token, env));
            try (NSecureString good = NSecureString.ofSecure("s3cr3t-value".toCharArray())) {
                assertFalse(agent.verify(token, good, env));
            }
        } finally {
            if (oldBackend == null) {
                System.clearProperty("nuts.keychain.backend");
            } else {
                System.setProperty("nuts.keychain.backend", oldBackend);
            }
            if (oldCommand == null) {
                System.clearProperty("nuts.keychain.command");
            } else {
                System.setProperty("nuts.keychain.command", oldCommand);
            }
        }
    }

    @Test
    public void testUnavailableFallsBackToUnsupportedScore() {
        String oldBackend = System.getProperty("nuts.keychain.backend");
        String oldCommand = System.getProperty("nuts.keychain.command");
        try {
            System.setProperty("nuts.keychain.backend", "secret-tool");
            System.setProperty("nuts.keychain.command", "/definitely/not/a/real/command");
            assertEquals(-1, new OsKeychainAuthenticationAgentScorer().getScore(NScorableContext.of()));
        } finally {
            if (oldBackend == null) {
                System.clearProperty("nuts.keychain.backend");
            } else {
                System.setProperty("nuts.keychain.backend", oldBackend);
            }
            if (oldCommand == null) {
                System.clearProperty("nuts.keychain.command");
            } else {
                System.setProperty("nuts.keychain.command", oldCommand);
            }
        }
    }
}
