package net.thevpc.nuts.boot.internal.util;

import net.thevpc.nuts.boot.NBootArtifact;
import net.thevpc.nuts.boot.NBootDependency;
import net.thevpc.nuts.boot.NBootDescriptor;
import net.thevpc.nuts.boot.NBootOptionsInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The workspace-local record shared by boot and runtime. */
public final class NBootRuntimeRecord {
    private static final String FILE_NAME = "nuts-runtime-boot.tson";
    private static final Pattern ENTRY = Pattern.compile("([a-zA-Z0-9.]+):\"((?:[^\"\\\\]|\\\\[\"\\\\nrt])*)\"");

    private NBootRuntimeRecord() {
    }

    public static List<NBootArtifact> copyArtifacts(List<NBootArtifact> artifacts, Path directory) throws IOException {
        List<NBootArtifact> copies = new ArrayList<>(artifacts.size());
        for (int i = 0; i < artifacts.size(); i++) {
            NBootArtifact artifact = artifacts.get(i);
            Path source = NBootUtils.toFile(artifact.url()).toPath();
            Path target = Files.createDirectory(directory.resolve(Integer.toString(i))).resolve(source.getFileName());
            Files.copy(source, target);
            copies.add(new NBootArtifact(artifact.id(), target.toUri().toURL(), artifact.isIncludedInClasspath()));
        }
        return copies;
    }

    public static boolean load(Path workspace, String apiVersion, NBootOptionsInfo options) throws IOException {
        Path file = workspace.resolve(FILE_NAME);
        if (!Files.isRegularFile(file) || Files.size(file) > 1024 * 1024) {
            return false;
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isEmpty()) {
                continue;
            }
            Matcher entry = ENTRY.matcher(line);
            if (!entry.matches() || values.put(entry.group(1), unescape(entry.group(2))) != null) {
                return false;
            }
        }
        String runtimeId = values.get("runtime.id");
        if (!apiVersion.equals(values.get("api.version")) || NBootUtils.isBlank(runtimeId)
                || !System.getProperty("os.name", "").equals(values.get("platform.os"))
                || !System.getProperty("os.arch", "").equals(values.get("platform.arch"))
                || (options.runtimeId() != null && !options.runtimeId().equals(runtimeId))) {
            return false;
        }
        String javaCommand = NBootUtils.firstNonNull(options.javaCommand(), values.get("java.command"));
        String javaOptions = NBootUtils.firstNonNull(options.javaOptions(), values.get("java.options"));
        if ((!NBootUtils.isBlank(javaCommand) && !NBootUtils.isActualJavaCommand(javaCommand))
                || (!NBootUtils.isBlank(javaOptions) && !NBootUtils.isActualJavaOptions(javaOptions))) {
            return false;
        }
        List<NBootArtifact> artifacts = new ArrayList<>();
        for (int i = 0; values.containsKey("jar." + i + ".id"); i++) {
            String key = "jar." + i;
            String id = values.get(key + ".id");
            String location = values.get(key + ".path");
            if (NBootUtils.isBlank(id) || NBootUtils.isBlank(location)) {
                return false;
            }
            Path jar = workspace.resolve(location).normalize();
            artifacts.add(new NBootArtifact(id, jar.toUri().toURL(), false));
        }
        if (artifacts.isEmpty() || !runtimeId.equals(artifacts.get(0).id())) {
            return false;
        }
        List<NBootDependency> dependencies = new ArrayList<>();
        for (int i = 0; values.containsKey("dependency." + i); i++) {
            dependencies.add(NBootDependency.of(values.get("dependency." + i)));
        }
        options.apiVersion(apiVersion).runtimeId(runtimeId);
        options.runtimeBootDescriptor(new NBootDescriptor().id(runtimeId).dependencies(dependencies));
        options.runtimeBootArtifacts(artifacts);
        return true;
    }

    public static void checkArtifacts(List<NBootArtifact> artifacts) throws IOException {
        for (NBootArtifact artifact : artifacts) {
            Path jar = NBootUtils.toFile(artifact.url()).toPath();
            if (!Files.isRegularFile(jar) || !Files.isReadable(jar) || Files.size(jar) == 0) {
                throw new IOException("Missing or unreadable runtime JAR: " + jar);
            }
        }
    }

    /**
     * Remove the cached runtime record and the JARs it references. This is used
     * when the workspace runtime has to be repaired: keeping the old JARs around
     * would make the next resolution pick them up again from the workspace-local
     * repository instead of fetching the current build.
     */
    public static void deleteCachedArtifacts(Path workspace) {
        Path file = workspace.resolve(FILE_NAME);
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            List<Path> jars = new ArrayList<>();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                Matcher entry = ENTRY.matcher(line);
                if (entry.matches() && entry.group(1).startsWith("jar.") && entry.group(1).endsWith(".path")) {
                    Path jar = workspace.resolve(unescape(entry.group(2))).normalize();
                    if (jar.startsWith(workspace.normalize())) {
                        jars.add(jar);
                    }
                }
            }
            Files.deleteIfExists(file);
            for (Path jar : jars) {
                Files.deleteIfExists(jar);
            }
        } catch (IOException | RuntimeException ignored) {
            // best effort: bootstrap will fall back to the regular resolution path
        }
    }

    public static void save(Path workspace, NBootOptionsInfo options, String javaCommand, String javaOptions) throws IOException {
        List<NBootArtifact> artifacts = options.runtimeBootArtifacts();
        NBootDescriptor descriptor = options.runtimeBootDescriptor();
        if (artifacts.isEmpty() || descriptor == null || !artifacts.get(0).id().equals(options.runtimeId())) {
            return;
        }
        workspace = workspace.toAbsolutePath().normalize();
        StringBuilder contents = new StringBuilder();
        append(contents, "api.version", options.apiVersion());
        append(contents, "runtime.id", options.runtimeId());
        append(contents, "platform.os", System.getProperty("os.name", ""));
        append(contents, "platform.arch", System.getProperty("os.arch", ""));
        if (!NBootUtils.isBlank(javaCommand)) {
            append(contents, "java.command", javaCommand);
        }
        if (!NBootUtils.isBlank(javaOptions)) {
            append(contents, "java.options", javaOptions);
        }
        for (int i = 0; i < artifacts.size(); i++) {
            NBootArtifact artifact = artifacts.get(i);
            Path jar;
            try {
                jar = Paths.get(artifact.url().toURI()).toAbsolutePath().normalize();
            } catch (Exception ex) {
                throw new IOException("Expected a local runtime JAR", ex);
            }
            append(contents, "jar." + i + ".id", artifact.id());
            append(contents, "jar." + i + ".path", (jar.startsWith(workspace) ? workspace.relativize(jar) : jar).toString());
        }
        List<NBootDependency> dependencies = descriptor.dependencies();
        for (int i = 0; i < dependencies.size(); i++) {
            append(contents, "dependency." + i, dependencies.get(i).toString());
        }
        byte[] bytes = contents.toString().getBytes(StandardCharsets.UTF_8);
        Path target = workspace.resolve(FILE_NAME);
        if (Files.isRegularFile(target) && Files.size(target) == bytes.length
                && Arrays.equals(bytes, Files.readAllBytes(target))) {
            return;
        }
        Path temporary = Files.createTempFile(workspace, FILE_NAME, ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static void invalidate(Path workspace) throws IOException {
        Files.deleteIfExists(workspace.resolve(FILE_NAME));
    }

    private static void append(StringBuilder contents, String key, String value) {
        contents.append(key).append(":\"").append(value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")).append("\"\n");
    }

    private static String unescape(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\') {
                c = value.charAt(++i);
                c = c == 'n' ? '\n' : c == 'r' ? '\r' : c == 't' ? '\t' : c;
            }
            result.append(c);
        }
        return result.toString();
    }
}
