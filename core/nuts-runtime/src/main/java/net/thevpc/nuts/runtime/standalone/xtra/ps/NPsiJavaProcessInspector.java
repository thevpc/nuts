package net.thevpc.nuts.runtime.standalone.xtra.ps;


import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.io.File;
import net.thevpc.nuts.io.NJavaProcessInfo;
import java.io.InputStream;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves JVM process details from the already-collected command line and the
 * JDK installation layout: main class (or {@code -jar} target), Java home and
 * version read from the JDK {@code release} file. No extra process is spawned;
 * version lookups are cached per Java home.
 */
public final class NPsiJavaProcessInspector {
    private static final ConcurrentMap<String, String> VERSION_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentMap<String, JarMetadata> JAR_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentMap<String, Boolean> CLASS_CACHE = new ConcurrentHashMap<>();
    private static final Pattern RELEASE_VERSION = Pattern.compile("JAVA_VERSION\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern DIR_JAVA_DOT = Pattern.compile("(?i)(?:jdk|jre|java)[-_]?1\\.(\\d+)\\.(\\d+)(?:_(\\d+))?");
    private static final Pattern DIR_JAVA = Pattern.compile("(?i)(?:jdk|jre|java)[-_]?(\\d+(?:\\.\\d+)*)");

    private NPsiJavaProcessInspector() {
    }

    /** Returns JVM details for Java processes, or {@code null} for non-Java processes. */
    public static NJavaProcessInfo inspect(long pid, String processName, String cmdLine, String[] cmdLineArgs) {
        return inspect(pid, processName, cmdLine, cmdLineArgs, true);
    }

    public static NJavaProcessInfo inspect(long pid, String processName, String cmdLine, String[] cmdLineArgs,
                                           boolean allowLocal) {
        List<String> tokens;
        if (cmdLineArgs != null && cmdLineArgs.length > 0) {
            tokens = Arrays.asList(cmdLineArgs);
        } else {
            tokens = splitCommandLine(cmdLine);
        }
        String exe = tokens.isEmpty() ? "" : tokens.get(0);
        if (!isJavaName(processName) && !isJavaName(baseName(exe))) {
            return null;
        }
        String javaHome = allowLocal ? resolveJavaHome(pid, exe) : javaHomeFromExecutable(exe);
        String version = "";
        if (!javaHome.isEmpty()) {
            version = VERSION_CACHE.computeIfAbsent(javaHome, NPsiJavaProcessInspector::detectVersion);
        }
        String target = "";
        boolean jar = false;
        String mainJarPath = null;
        List<String> jvmArgs = new ArrayList<>();
        List<String> classPath = new ArrayList<>();
        for (int i = 1; i < tokens.size(); i++) {
            String a = tokens.get(i);
            if (a == null || a.isEmpty()) {
                continue;
            }
            if (a.equals("-jar")) {
                jvmArgs.add(a);
                if (i + 1 < tokens.size()) {
                    target = tokens.get(i + 1);
                    mainJarPath = target;
                    jar = true;
                }
                break;
            }
            if (a.equals("-m") || a.equals("--module")) {
                jvmArgs.add(a);
                if (i + 1 < tokens.size()) {
                    target = tokens.get(i + 1);
                    jvmArgs.add(target);
                }
                break;
            }
            if (a.equals("-cp") || a.equals("-classpath") || a.equals("--class-path")) {
                if (i + 1 < tokens.size()) {
                    addClassPath(classPath, tokens.get(++i));
                }
                continue;
            }
            if (a.startsWith("--class-path=")) {
                addClassPath(classPath, a.substring("--class-path=".length()));
                continue;
            }
            if (a.equals("-p") || a.equals("--module-path") || a.equals("--upgrade-module-path")
                    || a.equals("--limit-modules") || a.equals("--add-modules") || a.equals("--add-opens")
                    || a.equals("--add-exports") || a.equals("--add-reads") || a.equals("--patch-module")
                    || a.equals("--enable-native-access") || a.equals("-javaagent") || a.equals("-agentpath")
                    || a.equals("-agentlib")) {
                jvmArgs.add(a);
                if (i + 1 < tokens.size()) {
                    jvmArgs.add(tokens.get(++i));
                }
                continue;
            }
            if (a.startsWith("-")) {
                // -Dkey=value, -Xmx..., --add-opens=..., -javaagent:..., -splash:...
                jvmArgs.add(a);
                continue;
            }
            target = a;
            break;
        }
        String appId = "";
        String appName = "";
        JarMetadata meta = null;
        if (jar && mainJarPath != null) {
            meta = readJarMetadata(mainJarPath);
            if (meta == null) {
                meta = metadataFromWorkspacePath(mainJarPath);
            }
        } else if (!target.isEmpty() && !classPath.isEmpty()) {
            for (String entry : classPath) {
                if (entryMatchesMainClass(entry, target)) {
                    meta = readJarMetadata(entry);
                    if (meta == null) {
                        meta = metadataFromWorkspacePath(entry);
                    }
                    break;
                }
            }
            if (meta == null) {
                // Fallback for exploded class dirs or unusual layouts: first Nuts-looking jar.
                for (String entry : classPath) {
                    JarMetadata m = readJarMetadata(entry);
                    if (m == null) {
                        m = metadataFromWorkspacePath(entry);
                    }
                    if (m != null && (m.appId.startsWith("net.thevpc.nuts") || entry.contains(".nuts"))) {
                        meta = m;
                        break;
                    }
                }
            }
        }
        if (meta != null) {
            appId = meta.appId;
            appName = meta.appName;
        }
        return new NJavaProcessInfo(target, jar, version, javaHome,
                jvmArgs, classPath, appId, appName);
    }

    private static void addClassPath(List<String> out, String raw) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        // Running process path separator is normally the same as this JVM's;
        // accept both ':' and ';' when one clearly looks like a Windows drive/path.
        String sep = File.pathSeparator;
        String[] parts = raw.split(sep.equals(":") ? ":" : ";", -1);
        for (String p : parts) {
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
    }

    private static boolean entryMatchesMainClass(String entry, String mainClass) {
        String m = mainClass;
        int slash = m.indexOf('/');
        if (slash >= 0) {
            m = m.substring(slash + 1);
        }
        if (!m.contains(".")) {
            return false;
        }
        String classRel = m.replace('.', '/') + ".class";
        Path path = Paths.get(entry);
        try {
            if (Files.isDirectory(path)) {
                return Files.isRegularFile(path.resolve(classRel));
            }
            if (Files.isRegularFile(path)) {
                String key = entry + "|" + classRel;
                return CLASS_CACHE.computeIfAbsent(key, k -> {
                    try (JarFile jf = new JarFile(entry)) {
                        return jf.getEntry(classRel) != null;
                    } catch (Throwable t) {
                        return false;
                    }
                });
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static final class JarMetadata {
        final String appId;
        final String appName;

        JarMetadata(String appId, String appName) {
            this.appId = appId == null ? "" : appId;
            this.appName = appName == null ? "" : appName;
        }
    }

    private static JarMetadata readJarMetadata(String path) {
        if (path == null || path.isEmpty() || !path.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return null;
        }
        Path p = Paths.get(path);
        long modified;
        long size;
        try {
            if (!Files.isRegularFile(p)) {
                return null;
            }
            modified = Files.getLastModifiedTime(p).toMillis();
            size = Files.size(p);
        } catch (Throwable t) {
            return null;
        }
        String key = path + "|" + modified + "|" + size;
        JarMetadata cached = JAR_CACHE.get(key);
        if (cached != null) {
            return cached.appId.isEmpty() && cached.appName.isEmpty() ? null : cached;
        }
        String group = "";
        String artifact = "";
        String version = "";
        String title = "";
        try (JarFile jf = new JarFile(path)) {
            try {
                Manifest mf = jf.getManifest();
                if (mf != null) {
                    String t = mf.getMainAttributes().getValue("Implementation-Title");
                    if (t != null) {
                        title = t.trim();
                    }
                }
            } catch (Throwable ignored) {
            }
            java.util.Enumeration<JarEntry> en = jf.entries();
            while (en.hasMoreElements()) {
                JarEntry e = en.nextElement();
                String name = e.getName();
                if (name.startsWith("META-INF/maven/") && name.endsWith("/pom.properties")) {
                    try (InputStream in = jf.getInputStream(e)) {
                        Properties props = new Properties();
                        props.load(in);
                        String g = props.getProperty("groupId", "").trim();
                        String a = props.getProperty("artifactId", "").trim();
                        String v = props.getProperty("version", "").trim();
                        if (!g.isEmpty() && !a.isEmpty()) {
                            group = g;
                            artifact = a;
                            version = v;
                            break;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        String appId = !group.isEmpty() && !artifact.isEmpty()
                ? group + ":" + artifact + (version.isEmpty() ? "" : "#" + version)
                : "";
        String appName = !title.isEmpty() ? title : artifact;
        JarMetadata meta = new JarMetadata(appId, appName);
        if (JAR_CACHE.size() > 512) {
            JAR_CACHE.clear();
            CLASS_CACHE.clear();
        }
        JAR_CACHE.put(key, meta);
        return meta.appId.isEmpty() && meta.appName.isEmpty() ? null : meta;
    }

    /** Derives Maven coordinates from Nuts/Maven workspace paths such as {@code .../lib/id/group/.../artifact/version/artifact-version.jar}. */
    static JarMetadata metadataFromWorkspacePath(String path) {
        if (path == null) {
            return null;
        }
        String normalized = path.replace('\\', '/');
        if (!normalized.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return null;
        }
        String[] segs = normalized.split("/");
        String[] markers = {"/lib/id/", "/maven-local/", "/repository/"};
        int start = -1;
        for (String marker : markers) {
            int idx = normalized.lastIndexOf(marker);
            if (idx >= 0) {
                start = idx + marker.length();
                break;
            }
        }
        if (start < 0) {
            return null;
        }
        String rest = normalized.substring(start);
        String[] parts = rest.split("/");
        if (parts.length < 4) {
            return null;
        }
        String fileName = parts[parts.length - 1];
        String version = parts[parts.length - 2];
        String artifact = parts[parts.length - 3];
        StringBuilder group = new StringBuilder();
        for (int i = 0; i < parts.length - 3; i++) {
            if (i > 0) {
                group.append('.');
            }
            group.append(parts[i]);
        }
        if (group.length() == 0 || artifact.isEmpty() || version.isEmpty()) {
            return null;
        }
        String appId = group + ":" + artifact + "#" + version;
        return new JarMetadata(appId, artifact);
    }

    private static long currentPid() {
        try {
            String n = java.lang.management.ManagementFactory.getRuntimeMXBean().getName();
            int at = n.indexOf('@');
            return Long.parseLong(at > 0 ? n.substring(0, at) : n);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    static boolean isJavaName(String name) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase(Locale.ROOT);
        return n.equals("java") || n.equals("javaw") || n.equals("java.exe") || n.equals("javaw.exe");
    }

    private static String baseName(String path) {
        if (path == null) {
            return "";
        }
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    static String resolveJavaHome(long pid, String exe) {
        String fromExe = javaHomeFromExecutable(exe);
        if (!fromExe.isEmpty()) {
            return fromExe;
        }
        if (pid > 0) {
            try {
                Path procExe = Paths.get("/proc", Long.toString(pid), "exe");
                if (Files.isSymbolicLink(procExe)) {
                    String real = Files.readSymbolicLink(procExe).toString();
                    String home = javaHomeFromExecutable(real);
                    if (!home.isEmpty()) {
                        return home;
                    }
                }
            } catch (Throwable ignored) {
            }
            if (pid == currentPid()) {
                String current = System.getProperty("java.home", "");
                if (!current.isEmpty()) {
                    return current;
                }
            }
        }
        String which = null;
        try {
            which = net.thevpc.nuts.platform.NEnv.of().which("java").orNull();
        } catch (Throwable ignored) {
        }
        if (which != null) {
            String home = javaHomeFromExecutable(which);
            if (!home.isEmpty()) {
                return home;
            }
        }
        return "";
    }

    static String javaHomeFromExecutable(String exe) {
        if (exe == null || exe.trim().isEmpty()) {
            return "";
        }
        String e = exe.replace('\\', '/');
        String base = baseName(e).toLowerCase(Locale.ROOT);
        if (!(base.equals("java") || base.equals("javaw") || base.equals("java.exe") || base.equals("javaw.exe"))) {
            return "";
        }
        String lower = e.toLowerCase(Locale.ROOT);
        int idx = lower.lastIndexOf("/bin/");
        if (idx > 0) {
            return e.substring(0, idx);
        }
        if (idx == 0) {
            return "";
        }
        return "";
    }

    static String detectVersion(String javaHome) {
        String fromRelease = readReleaseVersion(Paths.get(javaHome, "release"));
        if (!fromRelease.isEmpty()) {
            return fromRelease;
        }
        String fromJreRelease = readReleaseVersion(Paths.get(javaHome, "jre", "release"));
        if (!fromJreRelease.isEmpty()) {
            return fromJreRelease;
        }
        Path fileName = Paths.get(javaHome).getFileName();
        if (fileName != null) {
            String n = fileName.toString();
            Matcher m = DIR_JAVA_DOT.matcher(n);
            if (m.find()) {
                String v = "1." + m.group(1) + "." + m.group(2);
                if (m.group(3) != null) {
                    v += "_" + m.group(3);
                }
                return v;
            }
            m = DIR_JAVA.matcher(n);
            if (m.find()) {
                return m.group(1);
            }
        }
        return "";
    }

    private static String readReleaseVersion(Path release) {
        try {
            if (!Files.isRegularFile(release) || Files.size(release) > 64 * 1024) {
                return "";
            }
            String text = new String(Files.readAllBytes(release), StandardCharsets.UTF_8);
            Matcher m = RELEASE_VERSION.matcher(text);
            if (m.find()) {
                return m.group(1).trim();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    static List<String> splitCommandLine(String cmdLine) {
        List<String> out = new ArrayList<>();
        if (cmdLine == null) {
            return out;
        }
        StringBuilder cur = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        boolean has = false;
        for (int i = 0; i < cmdLine.length(); i++) {
            char c = cmdLine.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
                has = true;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
                has = true;
            } else if (Character.isWhitespace(c) && !inSingle && !inDouble) {
                if (cur.length() > 0 || has) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    has = false;
                }
            } else {
                cur.append(c);
                has = true;
            }
        }
        if (cur.length() > 0 || has) {
            out.add(cur.toString());
        }
        return out;
    }
}
