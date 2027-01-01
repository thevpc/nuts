package net.thevpc.nuts.runtime.standalone.security;

import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScorableContext;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.security.NAuthenticationAgent;
import net.thevpc.nuts.security.NSecretCaller;
import net.thevpc.nuts.security.NSecureString;
import net.thevpc.nuts.security.NSecureToken;
import net.thevpc.nuts.security.NSecurityException;
import net.thevpc.nuts.spi.NComponentScope;
import net.thevpc.nuts.spi.NScopeType;
import net.thevpc.nuts.text.NMsg;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Authentication agent backed by the operating system keychain/credential facility.
 * Linux uses {@code secret-tool} (libsecret/GNOME keyring) or KWallet ({@code kwallet-query}),
 * macOS uses {@code security}, Windows uses DPAPI through PowerShell.
 *
 * Secrets are stored base64-encoded under a generated key reference; the token payload contains
 * only that reference. When no keychain backend is available the {@link OsKeychainAuthenticationAgentScorer} reports
 * {@link NScorable#UNSUPPORTED_SCORE}, so Nuts automatically falls back to the default agent.
 */
@NComponentScope(NScopeType.WORKSPACE)
@NScore(custom = OsKeychainAuthenticationAgentScorer.class)
public class OsKeychainAuthenticationAgent implements NAuthenticationAgent {
    public static final String AGENT_ID = "os-keychain#1";
    private static final String SERVICE = "nuts";
    private static final SecureRandom RANDOM = new SecureRandom();

    public OsKeychainAuthenticationAgent() {
    }

    @Override
    public String id() {
        return AGENT_ID;
    }

    public static boolean isAvailable() {
        return backend() != null;
    }

    public static String backendName() {
        KeychainBackend b = backend();
        return b == null ? "none" : b.name();
    }

    @Override
    public <T> T withSecret(NSecureToken id, NSecretCaller<T> consumer, Function<String, String> env) {
        checkToken(id);
        String value = backend().read(id.payload());
        if (value == null) {
            throw new NSecurityException(NMsg.ofC("secret not found in OS keychain: " + id.payload()));
        }
        char[] chars = decodeBase64(value);
        try (NSecureString secure = NSecureString.ofSecure(chars)) {
            return consumer.call(id, secure, env);
        } finally {
            Arrays.fill(chars, '\0');
        }
    }

    @Override
    public boolean verify(NSecureToken id, NSecureString candidate, Function<String, String> env) {
        checkToken(id);
        String stored = backend().read(id.payload());
        if (stored == null) {
            return false;
        }
        char[] storedChars = decodeBase64(stored);
        try {
            if (storedChars.length > 2 && storedChars[0] == 'H' && storedChars[1] == ':') {
                String record = new String(storedChars, 2, storedChars.length - 2);
                String[] parts = record.split(":");
                if (parts.length != 2) {
                    return false;
                }
                byte[] salt = Base64.getDecoder().decode(parts[0]);
                byte[] expected = Base64.getDecoder().decode(parts[1]);
                if (candidate == null) {
                    candidate = NSecureString.ofEmpty();
                }
                final byte[][] candidateHash = new byte[1][];
                candidate.callWithContent(c -> candidateHash[0] = hash(c, salt));
                return MessageDigest.isEqual(expected, candidateHash[0]);
            }
            if (candidate == null) {
                candidate = NSecureString.ofEmpty();
            }
            final char[][] candidateChars = new char[1][];
            candidate.callWithContent(c -> candidateChars[0] = Arrays.copyOf(c, c.length));
            try {
                return MessageDigest.isEqual(toBytes(storedChars), toBytes(candidateChars[0]));
            } finally {
                Arrays.fill(candidateChars[0], '\0');
            }
        } finally {
            Arrays.fill(storedChars, '\0');
        }
    }

    @Override
    public boolean removeCredentials(NSecureToken id, Function<String, String> envProvider) {
        if (id == null) {
            return false;
        }
        return backend().delete(id.payload());
    }

    @Override
    public NSecureToken addSecret(NSecureString credentials, Function<String, String> env) {
        if (credentials == null) {
            credentials = NSecureString.ofEmpty();
        }
        String key = "nuts-" + UUID.randomUUID().toString();
        char[][] chars = new char[1][];
        credentials.callWithContent(c -> chars[0] = Arrays.copyOf(c, c.length));
        try {
            String encoded = Base64.getEncoder().encodeToString(toBytes(chars[0]));
            if (!backend().store(key, encoded)) {
                throw new NSecurityException(NMsg.ofC("cannot store secret in OS keychain"));
            }
            return new NSecureToken(id(), key);
        } finally {
            if (chars[0] != null) {
                Arrays.fill(chars[0], '\0');
            }
        }
    }

    @Override
    public NSecureToken updateSecret(NSecureToken old, NSecureString credentials, Function<String, String> env) {
        NSecureToken created = addSecret(credentials, env);
        if (old != null && !old.payload().equals(created.payload())) {
            removeCredentials(old, env);
        }
        return created;
    }

    @Override
    public NSecureToken addOneWayCredential(NSecureString password, Function<String, String> env) {
        if (password == null) {
            password = NSecureString.ofEmpty();
        }
        String key = "nuts-" + UUID.randomUUID().toString();
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        final byte[][] hash = new byte[1][];
        password.callWithContent(c -> hash[0] = hash(c, salt));
        String record = "H:" + Base64.getEncoder().encodeToString(salt) + ":"
                + Base64.getEncoder().encodeToString(hash[0]);
        String encoded = Base64.getEncoder().encodeToString(record.getBytes(StandardCharsets.UTF_8));
        if (!backend().store(key, encoded)) {
            throw new NSecurityException(NMsg.ofC("cannot store one-way credential in OS keychain"));
        }
        return new NSecureToken(id(), key);
    }

    @Override
    public NSecureToken updateOneWay(NSecureToken old, NSecureString credentials, Function<String, String> env) {
        NSecureToken created = addOneWayCredential(credentials, env);
        if (old != null && !old.payload().equals(created.payload())) {
            removeCredentials(old, env);
        }
        return created;
    }

    private static void checkToken(NSecureToken id) {
        if (id == null || !AGENT_ID.equals(id.agentId()) || id.payload() == null || id.payload().isEmpty()) {
            throw new NSecurityException(NMsg.ofC("invalid OS keychain token"));
        }
    }

    private static char[] decodeBase64(String value) {
        try {
            return new String(Base64.getDecoder().decode(value.trim()), StandardCharsets.UTF_8).toCharArray();
        } catch (RuntimeException e) {
            throw new NSecurityException(NMsg.ofC("invalid keychain secret payload"));
        }
    }

    private static byte[] toBytes(char[] chars) {
        return new String(chars).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] hash(char[] chars, byte[] salt) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            md.update(toBytes(chars));
            return md.digest();
        } catch (Exception e) {
            throw new NSecurityException(NMsg.ofC("cannot hash credential"));
        }
    }

    private static KeychainBackend backend() {
        String mode = System.getProperty("nuts.keychain.backend");
        if (mode == null || mode.trim().isEmpty()) {
            mode = System.getenv("NUTS_KEYCHAIN_BACKEND");
        }
        if (mode == null || mode.trim().isEmpty()) {
            mode = "auto";
        }
        mode = mode.trim().toLowerCase(Locale.ROOT);
        if ("none".equals(mode) || "off".equals(mode) || "false".equals(mode)) {
            return null;
        }
        if (!"auto".equals(mode)) {
            return create(mode);
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            return create("macos-security");
        }
        if (os.contains("win")) {
            return create("windows-dpapi");
        }
        KeychainBackend st = create("secret-tool");
        if (st != null) {
            return st;
        }
        return create("kwallet");
    }

    private static KeychainBackend create(String name) {
        switch (name) {
            case "secret-tool": {
                String bin = command("secret-tool");
                return bin == null ? null : new SecretToolBackend(bin);
            }
            case "macos-security":
            case "security": {
                String bin = System.getProperty("nuts.keychain.command");
                if (bin == null || bin.trim().isEmpty()) {
                    bin = "/usr/bin/security";
                }
                return isExecutable(bin) ? new MacSecurityBackend(bin) : null;
            }
            case "windows-dpapi":
            case "powershell": {
                String bin = command("powershell.exe");
                if (bin == null) {
                    bin = command("pwsh");
                }
                return bin == null ? null : new WindowsDpapiBackend(bin, command("powershell.exe"));
            }
            case "kwallet": {
                String bin = command("kwallet-query");
                if (bin == null || !walletFileExists()) {
                    return null;
                }
                return new KWalletBackend(bin);
            }
            default:
                return null;
        }
    }

    private static boolean walletFileExists() {
        String home = System.getProperty("user.home", ".");
        return new File(home, ".local/share/kwalletd/kdewallet.kwl").isFile()
                || new File(home, ".kde/share/apps/kwallet/kdewallet.kwl").isFile();
    }

    private static String command(String name) {
        String override = System.getProperty("nuts.keychain.command");
        if (override != null && !override.trim().isEmpty() && (System.getProperty("nuts.keychain.backend") != null
                || name.equals("secret-tool"))) {
            return isExecutable(override.trim()) ? override.trim() : null;
        }
        String path = System.getenv("PATH");
        if (path != null) {
            for (String dir : path.split(File.pathSeparator)) {
                File f = new File(dir, name);
                if (f.isFile() && f.canExecute()) {
                    return f.getAbsolutePath();
                }
            }
        }
        return null;
    }

    private static boolean isExecutable(String path) {
        if (path == null) {
            return false;
        }
        File f = new File(path);
        return f.isFile() && f.canExecute();
    }

    private interface KeychainBackend {
        String name();

        boolean store(String key, String value);

        String read(String key);

        boolean delete(String key);
    }

    private static final class Result {
        final int exit;
        final byte[] out;
        final String err;

        Result(int exit, byte[] out, String err) {
            this.exit = exit;
            this.out = out;
            this.err = err;
        }
    }

    private static Result exec(List<String> cmd, byte[] stdin, long timeoutMillis) {
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            Process p = pb.start();
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final ByteArrayOutputStream err = new ByteArrayOutputStream();
            Thread to = new Thread(() -> copy(p.getInputStream(), out), "nuts-keychain-out");
            Thread te = new Thread(() -> copy(p.getErrorStream(), err), "nuts-keychain-err");
            to.setDaemon(true);
            te.setDaemon(true);
            to.start();
            te.start();
            try (OutputStream os = p.getOutputStream()) {
                if (stdin != null) {
                    os.write(stdin);
                }
            } catch (Exception ignored) {
            }
            boolean done = p.waitFor(timeoutMillis, TimeUnit.MILLISECONDS);
            if (!done) {
                p.destroyForcibly();
                return new Result(-1, new byte[0], "timeout");
            }
            to.join(1000);
            te.join(1000);
            return new Result(p.exitValue(), out.toByteArray(),
                    new String(err.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new Result(-1, new byte[0], e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private static void copy(InputStream in, ByteArrayOutputStream out) {
        try {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
        } catch (Exception ignored) {
        }
    }

    private static final class SecretToolBackend implements KeychainBackend {
        private final String bin;

        SecretToolBackend(String bin) {
            this.bin = bin;
        }

        @Override
        public String name() {
            return "secret-tool";
        }

        @Override
        public boolean store(String key, String value) {
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("store");
            cmd.add("--label");
            cmd.add("nuts:" + key);
            cmd.add("service");
            cmd.add(SERVICE);
            cmd.add("key");
            cmd.add(key);
            Result r = exec(cmd, value.getBytes(StandardCharsets.UTF_8), 15_000);
            return r.exit == 0;
        }

        @Override
        public String read(String key) {
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("lookup");
            cmd.add("service");
            cmd.add(SERVICE);
            cmd.add("key");
            cmd.add(key);
            Result r = exec(cmd, null, 15_000);
            if (r.exit != 0 || r.out.length == 0) {
                return null;
            }
            String s = new String(r.out, StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : s;
        }

        @Override
        public boolean delete(String key) {
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("clear");
            cmd.add("service");
            cmd.add(SERVICE);
            cmd.add("key");
            cmd.add(key);
            Result r = exec(cmd, null, 15_000);
            return r.exit == 0;
        }
    }

    private static final class MacSecurityBackend implements KeychainBackend {
        private final String bin;

        MacSecurityBackend(String bin) {
            this.bin = bin;
        }

        @Override
        public String name() {
            return "macos-security";
        }

        @Override
        public boolean store(String key, String value) {
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("add-generic-password");
            cmd.add("-U");
            cmd.add("-a");
            cmd.add("nuts");
            cmd.add("-s");
            cmd.add(key);
            cmd.add("-w");
            cmd.add(value);
            return exec(cmd, null, 15_000).exit == 0;
        }

        @Override
        public String read(String key) {
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("find-generic-password");
            cmd.add("-a");
            cmd.add("nuts");
            cmd.add("-s");
            cmd.add(key);
            cmd.add("-w");
            Result r = exec(cmd, null, 15_000);
            if (r.exit != 0 || r.out.length == 0) {
                return null;
            }
            String s = new String(r.out, StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : s;
        }

        @Override
        public boolean delete(String key) {
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("delete-generic-password");
            cmd.add("-a");
            cmd.add("nuts");
            cmd.add("-s");
            cmd.add(key);
            return exec(cmd, null, 15_000).exit == 0;
        }
    }

    private static final class WindowsDpapiBackend implements KeychainBackend {
        private final String bin;
        private final String legacyBin;

        WindowsDpapiBackend(String bin, String legacyBin) {
            this.bin = bin;
            this.legacyBin = legacyBin;
        }

        @Override
        public String name() {
            return "windows-dpapi";
        }

        @Override
        public boolean store(String key, String value) {
            String file = fileFor(key);
            String script = "$ErrorActionPreference='Stop';"
                    + "$b=[Text.Encoding]::UTF8.GetBytes([Console]::In.ReadToEnd());"
                    + "$p=[Security.Cryptography.ProtectedData]::Protect($b,$null,[Security.Cryptography.DataProtectionScope]::CurrentUser);"
                    + "$d=Split-Path -Parent '" + file.replace("'", "''") + "';"
                    + "[IO.Directory]::CreateDirectory($d)|Out-Null;"
                    + "[IO.File]::WriteAllText('" + file.replace("'", "''") + "',[Convert]::ToBase64String($p))";
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("-NoProfile");
            cmd.add("-NonInteractive");
            cmd.add("-Command");
            cmd.add(script);
            return exec(cmd, value.getBytes(StandardCharsets.UTF_8), 15_000).exit == 0;
        }

        @Override
        public String read(String key) {
            String file = fileFor(key);
            if (!new File(file).isFile()) {
                return null;
            }
            String script = "$ErrorActionPreference='Stop';"
                    + "$p=[Convert]::FromBase64String([IO.File]::ReadAllText('" + file.replace("'", "''") + "'));"
                    + "$b=[Security.Cryptography.ProtectedData]::Unprotect($p,$null,[Security.Cryptography.DataProtectionScope]::CurrentUser);"
                    + "[Console]::Out.Write([Convert]::ToBase64String($b))";
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("-NoProfile");
            cmd.add("-NonInteractive");
            cmd.add("-Command");
            cmd.add(script);
            Result r = exec(cmd, null, 15_000);
            if (r.exit != 0 || r.out.length == 0) {
                return null;
            }
            String s = new String(r.out, StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : s;
        }

        @Override
        public boolean delete(String key) {
            try {
                return Files.deleteIfExists(Paths.get(fileFor(key)));
            } catch (Exception e) {
                return false;
            }
        }

        private String fileFor(String key) {
            String base = System.getenv("LOCALAPPDATA");
            if (base == null || base.trim().isEmpty()) {
                base = Paths.get(System.getProperty("user.home", "."), ".nuts", "keychain").toString();
            } else {
                base = Paths.get(base, "Nuts", "keychain").toString();
            }
            return Paths.get(base, key + ".bin").toString();
        }
    }

    private static final class KWalletBackend implements KeychainBackend {
        private final String bin;

        KWalletBackend(String bin) {
            this.bin = bin;
        }

        @Override
        public String name() {
            return "kwallet";
        }

        private String entry(String key) {
            return SERVICE + "-" + key;
        }

        @Override
        public boolean store(String key, String value) {
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("-w");
            cmd.add(entry(key));
            cmd.add("kdewallet");
            Result r = exec(cmd, value.getBytes(StandardCharsets.UTF_8), 15_000);
            return r.exit == 0;
        }

        @Override
        public String read(String key) {
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("-r");
            cmd.add(entry(key));
            cmd.add("kdewallet");
            Result r = exec(cmd, null, 15_000);
            if (r.exit != 0 || r.out.length == 0) {
                return null;
            }
            String s = new String(r.out, StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : s;
        }

        @Override
        public boolean delete(String key) {
            // KWallet CLI cannot delete entries; overwrite with an empty value.
            List<String> cmd = new ArrayList<>();
            cmd.add(bin);
            cmd.add("-w");
            cmd.add(entry(key));
            cmd.add("kdewallet");
            exec(cmd, new byte[0], 15_000);
            return true;
        }
    }
}
