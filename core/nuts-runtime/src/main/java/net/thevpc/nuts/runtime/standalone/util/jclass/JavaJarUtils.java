package net.thevpc.nuts.runtime.standalone.util.jclass;

import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.command.NExecutionEntry;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.text.NVisitResult;
import net.thevpc.nuts.io.NIOException;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.runtime.standalone.io.util.ZipUtils;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.pom.api.NPom;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.pom.NPomXmlParser;
import net.thevpc.nuts.runtime.standalone.format.xml.XmlUtils;
import net.thevpc.nuts.runtime.standalone.xtra.execentries.DefaultNExecutionEntry;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NLiteral;
import net.thevpc.nuts.util.NIllegalArgumentException;
import net.thevpc.nuts.util.NRef;
import net.thevpc.nuts.util.NStringUtils;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.Attributes;
import java.util.jar.JarInputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

public class JavaJarUtils {


    public static NVersion[] parseJarClassVersions(InputStream jarStream) {
        if (!(jarStream instanceof BufferedInputStream)) {
            jarStream = new BufferedInputStream(jarStream);
        }
        Set<String> versions = new HashSet<>();
        ZipUtils.visitZipStream(jarStream, (path, input) -> {
            if (isBaseClass(path)) {
                try {
                    versions.add(readClassRelease(path, input));
                } catch (IOException ex) {
                    throw new NIOException(ex);
                }
            }
            return NVisitResult.CONTINUE;
        });
        return versions.stream().map(NVersion::of).map(NJavaSdkUtils::normalizedJavaVersion)
                .toArray(NVersion[]::new);
    }

    public static NVersion parseJarClassVersion(InputStream jarStream) {
        return Arrays.stream(parseJarClassVersions(jarStream)).max(Comparator.naturalOrder()).orElse(null);
    }

    private static boolean isBaseClass(String path) {
        String name = path.startsWith("/") ? path.substring(1) : path;
        return name.endsWith(".class") && !name.startsWith("META-INF/versions/") && !name.equals("module-info.class");
    }

    private static String readClassRelease(String path, InputStream input) throws IOException {
        DataInputStream header = new DataInputStream(input);
        if (header.readInt() != 0xcafebabe) {
            throw new NIllegalArgumentException(NMsg.ofC("invalid Java signature in %s", path));
        }
        int minor = header.readUnsignedShort();
        int major = header.readUnsignedShort();
        return JavaClassUtils.classVersionToSourceVersion(major, minor);
    }

    public static boolean hasMainClass(NPath jar) {
        try (InputStream input = jar.inputStream(); JarInputStream jarInput = new JarInputStream(input)) {
            Manifest manifest = jarInput.getManifest();
            return manifest != null && !NBlankable.isBlank(manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS));
        } catch (IOException ex) {
            throw new NIOException(ex);
        }
    }

    public static NVersion resolveRuntimeBytecodeVersion(NPath app, List<NPath> classpath) {
        Set<NPath> paths = new LinkedHashSet<>(classpath);
        if (app != null) {
            paths.add(app);
        }
        NVersion floor = null;
        for (NPath path : paths) {
            if (path != null && path.isRegularFile()) {
                NVersion version = parseJarClassVersion(path);
                if (version != null && (floor == null || version.compareTo(floor) > 0)) {
                    floor = version;
                }
            }
        }
        return floor;
    }

    public static Map<JClassVersion,List<String>> resolveJarJavaVersionsWithPaths(InputStream jarStream) {
        if (!(jarStream instanceof BufferedInputStream)) {
            jarStream = new BufferedInputStream(jarStream);
        }
        final Map<JClassVersion,List<String>> versions = new TreeMap<>((o1, o2) -> o2.compareTo(o1));
        ZipUtils.visitZipStream(jarStream, (path, inputStream) -> {
            if (path.endsWith(".class")) {
                JClassVersion mainClass = JavaClassUtils.resolveJClassVersion(inputStream).orNull();
                if (mainClass != null) {
                    versions.computeIfAbsent(mainClass,a->new ArrayList<>()).add(path);
                }
            }
            return NVisitResult.CONTINUE;
        });
        return versions;
    }

    public static Set<JClassVersion> resolveJarJavaVersions(InputStream jarStream) {
        if (!(jarStream instanceof BufferedInputStream)) {
            jarStream = new BufferedInputStream(jarStream);
        }
        final TreeSet<JClassVersion> versions = new TreeSet<>((o1, o2) -> o2.compareTo(o1));
        ZipUtils.visitZipStream(jarStream, (path, inputStream) -> {
            if (path.endsWith(".class")) {
                JClassVersion mainClass = JavaClassUtils.resolveJClassVersion(inputStream).orNull();
                if (mainClass != null) {
                    versions.add(mainClass);
                }
            }
            return NVisitResult.CONTINUE;
        });

        return versions;
    }

    public static List<NExecutionEntry> parseJarExecutionEntries(InputStream jarStream) {
        if (!(jarStream instanceof BufferedInputStream)) {
            jarStream = new BufferedInputStream(jarStream);
        }
        final LinkedHashSet<NExecutionEntry> classes = new LinkedHashSet<>();
        ZipUtils.visitZipStream(jarStream, (path, inputStream) -> {
            if (path.endsWith(".class")) {
                NExecutionEntry mainClass = JavaClassUtils.parseClassExecutionEntry(inputStream, path);
                if (mainClass != null) {
                    classes.add(mainClass);
                }
            } else if (path.equals("META-INF/MANIFEST.MF")) {
                Manifest manifest = new Manifest(inputStream);
                Attributes a = manifest.getMainAttributes();
                if (a != null) {
                    String v = a.getValue("Main-Class");
                    if (!NBlankable.isBlank(v)) {
                        v = NStringUtils.strip(v);
                        classes.add(new DefaultNExecutionEntry(v, true, false));
                    }
                }
            } else if (path.startsWith("META-INF/maven/") && path.endsWith("/pom.xml")) {
                NPom pom = new NPomXmlParser().parse(inputStream);
                final Element ee = pom.getXml().getDocumentElement();
                if (pom.getParent() != null && pom.getParent().getArtifactId().equals("spring-boot-starter-parent")) {
                    String springStartClass = NStringUtils.strip(pom.getProperties().get("start-class"));
                    if (springStartClass.length() > 0) {
                        classes.add(new DefaultNExecutionEntry(springStartClass, true, false));
                    }
                }
                XmlUtils.visitNode(ee, x -> {
                    String npath=XmlUtils.nodePath(x);
                    if (x instanceof Element) {
                        Element e = (Element) x;
                        if (XmlUtils.isNode(e, "build", "plugins", "plugin", "configuration", "archive", "manifest", "mainClass")) {
                            //              configuration   execution       executions      plugin
                            Node plugin = e.getParentNode().getParentNode().getParentNode().getParentNode();
                            NId pluginId = parseMavenPluginElement(plugin);
                            if (
                                    pluginId.shortName().equals("org.apache.maven.plugins:maven-assembly-plugin")
                                            || pluginId.shortName().equals("org.apache.maven.plugins:maven-jar-plugin")
                            ) {
                                String s = NStringUtils.strip(e.getTextContent());
                                if (s.length() > 0) {
                                    s = resolveMainClassString(s, pom);
                                    classes.add(new DefaultNExecutionEntry(s, true, false));
                                }
                            }
                        } else if (XmlUtils.isNode(e, "build", "plugins", "plugin", "executions", "execution", "configuration", "mainClass")) {
                            //              configuration   execution       executions      plugin
                            Node plugin = e.getParentNode().getParentNode().getParentNode().getParentNode();
                            NId pluginId = parseMavenPluginElement(plugin);
                            if (
                                    pluginId.artifactId().equals("onejar-maven-plugin")
                                            || pluginId.shortName().equals("org.springframework.boot:spring-boot-maven-plugin")
                                            || pluginId.shortName().equals("org.openjfx:javafx-maven-plugin")
                            ) {
                                String s = NStringUtils.strip(e.getTextContent());
                                if (s.length() > 0) {
                                    s = resolveMainClassString(s, pom);
                                    classes.add(new DefaultNExecutionEntry(s, true, false));
                                }
                            } else {
                                //what else?
                            }
                        } else if (XmlUtils.isNode(e, "build", "plugins", "plugin", "configuration", "mainClass")) {
                            //              configuration   execution       executions      plugin
                            Node plugin = e.getParentNode().getParentNode();
                            NId pluginId = parseMavenPluginElement(plugin);
                            if (pluginId.shortName().equals("org.springframework.boot:spring-boot-maven-plugin")) {
                                String s = NStringUtils.strip(e.getTextContent());
                                if (s.length() > 0) {
                                    s = resolveMainClassString(s, pom);
                                    classes.add(new DefaultNExecutionEntry(s, true, false));
                                }
                            }
                        } else if (XmlUtils.isNode(e, "build", "plugins", "plugin", "executions", "execution", "configuration", "transformers", "transformer", "mainClass")) {
                            //              configuration   execution       executions      plugin
                            Node plugin = e.getParentNode().getParentNode().getParentNode().getParentNode().getParentNode().getParentNode();
                            NId pluginId = parseMavenPluginElement(plugin);
                            if (
                                    pluginId.shortName().equals("org.apache.maven.plugins:maven-shade-plugin")
                            ) {
                                String s = NStringUtils.strip(e.getTextContent());
                                if (s.length() > 0) {
                                    s = resolveMainClassString(s, pom);
                                    classes.add(new DefaultNExecutionEntry(s, true, false));
                                }
                            }
                        }
                        return true;
                    }
                    return true;
                });
            } else if (path.startsWith("META-INF/nuts/") && (path.endsWith("/" + NConstants.Files.DESCRIPTOR_FILE_NAME) || path.endsWith("/" + NConstants.Files.LEGACY_DESCRIPTOR_FILE_NAME))
                    || path.equals("META-INF/" + NConstants.Files.DESCRIPTOR_FILE_NAME) || path.equals("META-INF/" + NConstants.Files.LEGACY_DESCRIPTOR_FILE_NAME)) {
                NDescriptor descriptor = NDescriptorParser.of().parse(inputStream).get();
                NArtifactCall executor = descriptor.executor();
                if (executor != null) {
                    List<String> arguments = executor.arguments();
                    for (int i = 0; i < arguments.size(); i++) {
                        String a = arguments.get(i);
                        if (a != null) {
                            if (a.startsWith("--main-class=")) {
                                classes.add(new DefaultNExecutionEntry(a.substring("--main-class=".length()), true, false));
                            } else if (a.equals("--main-class")) {
                                if (i + 1 < arguments.size()) {
                                    classes.add(new DefaultNExecutionEntry(arguments.get(++i), true, false));
                                }
                            }
                        }
                    }
                }
                NDescriptorProperty mc = descriptor.getProperty("nuts.mainClass").orNull();
                if (mc != null) {
                    String s = NStringUtils.strip(mc.value().asString().get());
                    if (!s.isEmpty()) {
                        s = resolveMainClassString(s, descriptor);
                        classes.add(new DefaultNExecutionEntry(s, true, false));
                    }
                }
            }
            return NVisitResult.CONTINUE;
        });

        Map<String, NExecutionEntry> found = new LinkedHashMap<>();
        for (NExecutionEntry entry : classes) {
            String cn = entry.name();
            NExecutionEntry a = found.get(cn);
            if (a == null) {
                found.put(cn, entry);
            } else {
                if (a.equals(entry)) {
                    //ignore
                } else {
                    NExecutionEntry e2 = new DefaultNExecutionEntry(
                            cn, entry.isDefaultEntry() || a.isDefaultEntry(),
                            entry.isApp() || a.isApp()
                    );
                    found.put(cn, e2);
                }
            }
        }
        List<NExecutionEntry> ee = new ArrayList<>(found.values());
        ee.sort(new Comparator<NExecutionEntry>() {
            @Override
            public int compare(NExecutionEntry o1, NExecutionEntry o2) {
                int x = (o1.isDefaultEntry() ? 0 : 1) - (o2.isDefaultEntry() ? 0 : 1);
                if (x != 0) {
                    return x;
                }
                x = (o1.isApp() ? 0 : 1) - (o2.isApp() ? 0 : 1);
                if (x != 0) {
                    return x;
                }
                return o1.name().compareTo(o2.name());
            }
        });
        return ee;
    }

    private static String resolveMainClassString(String nameOrVar, NPom pom) {
        if (nameOrVar.startsWith("${") && nameOrVar.endsWith("}")) {
            String e = pom.getProperties().get(nameOrVar.substring(2, nameOrVar.length() - 1));
            if (e != null) {
                return e;
            }
        }
        return nameOrVar;
    }

    private static String resolveMainClassString(String nameOrVar, NDescriptor pom) {
        if (nameOrVar.startsWith("${") && nameOrVar.endsWith("}")) {
            String e = pom.getPropertyValue(nameOrVar.substring(2, nameOrVar.length() - 1)).flatMap(NLiteral::asString).orNull();
            if (e != null) {
                return e;
            }
        }
        return nameOrVar;
    }

    public static NId parseMavenPluginElement(Node plugin) {
        NIdBuilder ib = NIdBuilder.of();
        for (Node node : XmlUtils.iterable(plugin)) {
            Element ne = XmlUtils.asElement(node);
            if (ne != null) {
                switch (ne.getNodeName()) {
                    case "groupId": {
                        ib.groupId(NStringUtils.strip(ne.getTextContent()));
                        break;
                    }
                    case "artifactId": {
                        ib.artifactId(NStringUtils.strip(ne.getTextContent()));
                        break;
                    }
                    case "version": {
                        ib.version(NStringUtils.strip(ne.getTextContent()));
                        break;
                    }
                }
            }
        }
        return ib.build();
    }

    public static NVersion parseJarClassVersion(NPath path) {
        if (path == null) {
            return null;
        }
        Path local = path.toPath().filter(p -> p.getFileSystem().equals(FileSystems.getDefault())).orNull();
        if (local != null) {
            ZipFile archive;
            try {
                archive = new ZipFile(local.toFile());
            } catch (ZipException ex) {
                // Classpath entries can also be ordinary files or ZIPs that only support sequential reads.
                return parseJarClassVersionFromStream(path);
            } catch (IOException ex) {
                throw new NIOException(ex);
            }
            try (ZipFile zip = archive) {
                Set<String> versions = new HashSet<>();
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (isBaseClass(entry.getName())) {
                        try (InputStream input = zip.getInputStream(entry)) {
                            versions.add(readClassRelease(entry.getName(), input));
                        }
                    }
                }
                return versions.stream().map(NVersion::of).map(NJavaSdkUtils::normalizedJavaVersion)
                        .max(Comparator.naturalOrder()).orElse(null);
            } catch (IOException ex) {
                throw new NIOException(ex);
            }
        }
        return parseJarClassVersionFromStream(path);
    }

    private static NVersion parseJarClassVersionFromStream(NPath path) {
        try (InputStream is = path.inputStream()) {
            return parseJarClassVersion(is);
        } catch (IOException ex) {
            throw new NIOException(ex);
        }
    }

    public static String parseDefaultModuleName(NPath jarStream) {
        if (jarStream == null) {
            return null;
        }
        try (InputStream is = jarStream.inputStream()) {
            return parseDefaultModuleName(is);
        } catch (IOException ex) {
            throw new NIOException(ex);
        }
    }

    public static String parseDefaultModuleName(InputStream jarStream) {
        NRef<String> automaticModuleName = NRef.ofNull();
        ZipUtils.visitZipStream(jarStream, (path, inputStream) -> {
            if ("META-INF/MANIFEST.MF".equals(path)) {
                try {
                    Manifest manifest = new Manifest(inputStream);
                    Attributes attrs = manifest.getMainAttributes();
                    for (Object o : attrs.keySet()) {
                        Attributes.Name attrName = (Attributes.Name) o;
                        if ("Automatic-Module-Name".equals(attrName.toString())) {
                            automaticModuleName.setNonNull(NStringUtils.stripToNull(attrs.getValue(attrName)));
                            return NVisitResult.TERMINATE;
                        }
                    }
                } finally {
                    inputStream.close();
                }
                return NVisitResult.TERMINATE;
            }
            return NVisitResult.CONTINUE;
        });
        return automaticModuleName.get();
    }

    public static JavaClassByteCode.ModuleInfo parseModuleInfo(NPath jar) {
        if (jar == null) {
            return null;
        }
        try (InputStream is = jar.inputStream()) {
            return parseModuleInfo(is);
        } catch (IOException ex) {
            throw new NIOException(ex);
        }
    }

    public static JavaClassByteCode.ModuleInfo parseModuleInfo(InputStream jarStream) {
        if (!(jarStream instanceof BufferedInputStream)) {
            jarStream = new BufferedInputStream(jarStream);
        }
        NRef<JavaClassByteCode.ModuleInfo> ref = NRef.ofNull();
        ZipUtils.visitZipStream(jarStream, (path, inputStream) -> {
            if (path.equals("module-info.class")) {
                JavaClassByteCode s = new JavaClassByteCode(inputStream, new JavaClassByteCode.Visitor() {
                    @Override
                    public NVisitResult visitClassAttributeModule(JavaClassByteCode.ModuleInfo mi) {
                        ref.set(mi);
                        return NVisitResult.CONTINUE;
                    }
                });
                return NVisitResult.TERMINATE;
            }
            return NVisitResult.CONTINUE;
        });
        return ref.get();
    }
}
