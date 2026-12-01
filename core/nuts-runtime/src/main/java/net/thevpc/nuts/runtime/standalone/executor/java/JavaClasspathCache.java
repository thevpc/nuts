package net.thevpc.nuts.runtime.standalone.executor.java;

import net.thevpc.nuts.artifact.NClasspathEntry;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.core.NRepository;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.runtime.standalone.atrifact.DefaultNClasspathEntry;
import net.thevpc.nuts.runtime.standalone.io.util.NAtomicFileWriter;
import net.thevpc.nuts.runtime.standalone.security.util.CoreDigestHelper;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Properties;

final class JavaClasspathCache {
    private final Path file;
    private final Path appPath;
    private final String installationDigest;

    JavaClasspathCache(NId id, Path appPath, List<String> options, boolean hasExtraClasspath) {
        NWorkspace workspace = NWorkspace.of();
        installationDigest = Objects.toString(NWorkspaceExt.of(workspace).getInstallationDigest(), "");
        this.appPath = appPath;

        StringBuilder key = new StringBuilder();
        appendKey(key, "runtime-bytecode-2");
        appendKey(key, workspace.runtimeId().toString());
        appendKey(key, NWorkspaceUtils.of().configureFetchEnv(id).toString());
        appendKey(key, appPath.toString());
        for (NRepository repository : workspace.repositories()) {
            if (repository.isEnabled()) {
                appendKey(key, "repository");
                appendKey(key, repository.name());
                appendKey(key, Objects.toString(repository.config().location(), ""));
                appendKey(key, Objects.toString(repository.config().mirrors(), ""));
            }
        }
        if (hasExtraClasspath) {
            appendKey(key, "extra-classpath");
            appendKey(key, System.getProperty("user.dir", ""));
            for (String group : workspace.allImports()) {
                appendKey(key, "import");
                appendKey(key, group);
            }
        }
        appendKey(key, "options");
        for (String option : options) {
            appendKey(key, option);
        }
        String hash = new CoreDigestHelper().append(key.toString().getBytes(StandardCharsets.UTF_8)).getDigest();
        file = NPath.of(NStoreKey.ofCache(workspace.apiId())).resolve("java-classpaths")
                .resolve(hash).toPath().get();
    }

    private static void appendKey(StringBuilder key, String value) {
        key.append(value.length()).append(':').append(value);
    }

    Entry load() {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Properties data = new Properties();
            data.load(reader);
            if (!installationDigest.equals(data.getProperty("workspace"))
                    || !fingerprint(appPath).equals(data.getProperty("app"))) {
                return null;
            }
            int count = Integer.parseInt(data.getProperty("entries"));
            List<NClasspathEntry> resolved = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Path path = Paths.get(data.getProperty("path." + i));
                if (!fingerprint(path).equals(data.getProperty("file." + i))) {
                    return null;
                }
                String id = data.getProperty("id." + i, "");
                resolved.add(new DefaultNClasspathEntry(id.isEmpty() ? null : NId.get(id).get(), NPath.of(path)));
            }
            String version = data.getProperty("bytecode-version", "");
            return new Entry(data.getProperty("main-class"), version.isEmpty() ? null : NVersion.of(version),
                    Boolean.parseBoolean(data.getProperty("java9")), resolved,
                    getList(data, "classpath"), getList(data, "module-path"), getList(data, "modules"));
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }

    void save(Entry entry) {
        try {
            Properties data = new Properties();
            data.setProperty("workspace", installationDigest);
            data.setProperty("app", fingerprint(appPath));
            data.setProperty("main-class", entry.mainClass);
            data.setProperty("bytecode-version", Objects.toString(entry.bytecodeVersion, ""));
            data.setProperty("java9", Boolean.toString(entry.java9));
            data.setProperty("entries", Integer.toString(entry.resolved.size()));
            for (int i = 0; i < entry.resolved.size(); i++) {
                NClasspathEntry node = entry.resolved.get(i);
                Path path = node.path().toPath().get().toAbsolutePath();
                data.setProperty("path." + i, path.toString());
                data.setProperty("file." + i, fingerprint(path));
                data.setProperty("id." + i, Objects.toString(node.id(), ""));
            }
            setList(data, "classpath", entry.classpath);
            setList(data, "module-path", entry.modulePath);
            setList(data, "modules", entry.modules);
            NAtomicFileWriter.write(file, StandardCharsets.UTF_8, writer -> data.store(writer, null));
        } catch (IOException | RuntimeException ex) {
            // A cache write must not prevent execution.
        }
    }

    private static String fingerprint(Path path) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
        return attributes.lastModifiedTime() + ":" + attributes.size() + ":" + attributes.fileKey();
    }

    private static List<String> getList(Properties data, String key) {
        int count = Integer.parseInt(data.getProperty(key));
        List<String> values = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            values.add(Objects.requireNonNull(data.getProperty(key + "." + i)));
        }
        return values;
    }

    private static void setList(Properties data, String key, List<String> values) {
        data.setProperty(key, Integer.toString(values.size()));
        for (int i = 0; i < values.size(); i++) {
            data.setProperty(key + "." + i, values.get(i));
        }
    }

    static final class Entry {
        final String mainClass;
        final NVersion bytecodeVersion;
        final boolean java9;
        final List<NClasspathEntry> resolved;
        final List<String> classpath;
        final List<String> modulePath;
        final List<String> modules;

        Entry(String mainClass, NVersion bytecodeVersion, boolean java9, List<NClasspathEntry> resolved,
              List<String> classpath, List<String> modulePath, List<String> modules) {
            this.mainClass = mainClass;
            this.bytecodeVersion = bytecodeVersion;
            this.java9 = java9;
            this.resolved = resolved;
            this.classpath = classpath;
            this.modulePath = modulePath;
            this.modules = modules;
        }
    }
}
