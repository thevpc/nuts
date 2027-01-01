package net.thevpc.nuts.core.test;

import net.thevpc.nuts.artifact.NDescriptor;
import net.thevpc.nuts.artifact.NDescriptorBuilder;
import net.thevpc.nuts.artifact.NEnvCondition;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.command.NFetchMode;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.core.NConfirmationMode;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.elem.NElementWriter;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.platform.NArchFamily;
import net.thevpc.nuts.platform.NOsFamily;
import net.thevpc.nuts.platform.NRuntimeDistribution;
import net.thevpc.nuts.platform.NRuntimeDistributionManager;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.util.MavenUtils;
import net.thevpc.nuts.runtime.standalone.util.filters.CoreFilterUtils;
import net.thevpc.nuts.runtime.standalone.util.jclass.JavaJarUtils;
import net.thevpc.nuts.runtime.standalone.util.jclass.JavaProvider;
import net.thevpc.nuts.util.NOptional;
import net.thevpc.nuts.runtime.standalone.util.jclass.NJavaSdkUtils;
import net.thevpc.nuts.runtime.standalone.util.jclass.NRuntimeDistributionImpl;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.ByteArrayInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

class JavaPlatformSelectionTest {
    @BeforeAll
    static void openWorkspace() {
        TestUtils.openNewMinTestWorkspace();
    }

    @Test
    void platformMatcherAcceptsAlternativesAndBothRangeSpellings() {
        for (String range : Arrays.asList("[8,21[", "[8,21)")) {
            List<String> platform = Arrays.asList("dotnet", "java#" + range);
            assertTrue(CoreFilterUtils.matchesPlatform("java#1.8.0_462", platform));
            assertTrue(CoreFilterUtils.matchesPlatform("java#20.0.2", platform));
            assertFalse(CoreFilterUtils.matchesPlatform("java#21.0.1", platform));
        }
        assertTrue(CoreFilterUtils.matchesPlatform("java#21.0.2", Collections.singletonList("java#17")));
        assertFalse(CoreFilterUtils.matchesPlatform("java#11", Collections.singletonList("java#17")));
    }

    @Test
    void descriptorRoundTripsAPlatformPreference(@TempDir Path dir) {
        NDescriptorBuilder builder = NDescriptorBuilder.of().id(NId.of("example:demo#1.0"));
        builder.condition().addPlatform("java#[8,21[")
                .platformPreference("latest");
        NDescriptor original = builder.build();

        NPath json = NPath.of(dir.resolve("descriptor.json"));
        NPath tson = NPath.of(dir.resolve("descriptor.tson"));
        NElementWriter.ofJson().print(original, json);
        NElementWriter.ofTson().print(original, tson);
        assertEquals("latest", NElementReader.ofJson().read(json).asObject().get().getObject("condition").get()
                .getStringValue("platformPreference").get());
        assertEquals(original.condition(), NElementReader.ofJson().read(json, NDescriptor.class).condition());
        assertEquals(original.condition(), NElementReader.ofTson().read(tson, NDescriptor.class).condition());
    }

    @Test
    void olderDescriptorsCanStillReadTheJavaPreference() {
        String legacyCondition = "{\"platformPreference\":{\"java\":\"lowest\"}}";
        NDescriptor legacyDescriptor = NElementReader.ofJson().read(
                "{\"id\":\"example:demo#1.0\",\"condition\":" + legacyCondition + "}", NDescriptor.class);
        assertEquals("lowest", legacyDescriptor.condition().platformPreference());
        assertEquals("lowest", NElementReader.ofJson().read(legacyCondition, NEnvCondition.class).platformPreference());
    }

    @Test
    void mavenRuntimeMetadataOverridesCompilerHints() {
        String compile = "<maven.compiler.release>8</maven.compiler.release>"
                + "<maven.compiler.target>21</maven.compiler.target>";
        NDescriptor imported = importPom(compile
                + "<nuts.java>[17,25)</nuts.java><nuts.java.preferred>latest</nuts.java.preferred>");
        assertEquals(Collections.singletonList("java#[17,25)"), imported.condition().platform());
        assertEquals("latest", imported.condition().platformPreference());
        assertEquals(1, NJavaSdkUtils.javaPlatformRequirements(imported, true).size());

        NDescriptor hint = importPom(compile);
        assertEquals(Collections.singletonList("java#8"), hint.condition().platform());
        assertEquals(Collections.singletonList(NVersion.of("8")), NJavaSdkUtils.javaPlatformRequirements(hint, false));
        assertTrue(NJavaSdkUtils.javaPlatformRequirements(hint, true).isEmpty());
    }

    @Test
    void localPoliciesSelectMajorsAndUseTheNewestPatch(@TempDir Path dir) throws IOException {
        registerJava(dir, "91.0.1");
        registerJava(dir, "91.0.3");
        registerJava(dir, "92.0.2");
        registerJava(dir, "93.0.1");
        NJavaSdkUtils java = NJavaSdkUtils.of();
        List<NVersion> required = Collections.singletonList(NVersion.of("[91,93)"));

        assertEquals("91.0.3", java.resolveApplicationJava(null, "lowest", required, null, "highest", false).get().version());
        assertEquals("92.0.2", java.resolveApplicationJava(null, "latest", required, null, "lowest", false).get().version());
        assertEquals("91.0.3", java.resolveApplicationJava(null, null, required, null, "92", false).get().version());
        assertEquals("92.0.2", java.resolveApplicationJava(null, "lowest", required, NVersion.of("92"), null, false).get().version());
        assertTrue(java.resolveApplicationJava(null, "current", required, null, null, true).isError());
        assertEquals("93.0.1", java.resolveJdkLocation("highest", false, false, false, null).get().version());
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void incompatiblePreferenceUsesWorkspaceDefaultAndFallsBackToJdk(@TempDir Path dir) throws IOException {
        Path bin = Files.createDirectory(dir.resolve("bin"));
        Path launcher = Files.write(bin.resolve("java"),
                "#!/bin/sh\nprintf 'openjdk version \"94.0.2\"\\n'\n".getBytes(StandardCharsets.UTF_8));
        assertTrue(launcher.toFile().setExecutable(true));
        Files.createFile(bin.resolve("javac"));
        Files.createFile(bin.resolve("jps"));

        NJavaSdkUtils java = NJavaSdkUtils.of();
        List<String> attempts = new ArrayList<>();
        List<JavaProvider> providers = new ArrayList<>(java.javaProviders());
        NWorkspace workspace = NWorkspace.of();
        String previousPreference = workspace.getConfigProperty("nuts.java.preferred")
                .flatMap(net.thevpc.nuts.util.NLiteral::asString).orNull();
        java.javaProviders().clear();
        java.javaProviders().add(new JavaProvider() {
            @Override
            public String getName() {
                return "test";
            }

            @Override
            public NOptional<NPath> resolveDownloadPath(String product, int version, NOsFamily os,
                    NArchFamily arch, NPath targetBin) {
                return NOptional.ofEmpty();
            }

            @Override
            public NOptional<NPath> resolveAndInstall(String product, int version, NOsFamily os,
                    NArchFamily arch, NPath targetBin) {
                attempts.add(product + "#" + version);
                return product.equals(NRuntimeDistribution.JAVA_PRODUCT_JDK) && version == 94
                        ? NOptional.of(NPath.of(dir)) : NOptional.ofEmpty();
            }
        });
        workspace.setConfigProperty("nuts.java.preferred", "94");
        NSession session = NSession.of().copy().fetchStrategy(NFetchStrategy.ONLINE).confirm(NConfirmationMode.YES);
        try {
            List<NVersion> required = Collections.singletonList(NVersion.of("[94.0.1,94.0.3)"));
            NId app = NId.of("example:provisioned#1.0");
            NRuntimeDistribution selected = session.callWith(
                    () -> java.resolveApplicationJava(app, null, required, null, "95", true).get());
            java.rememberApplicationJava(app, selected);
            assertEquals("94.0.2", selected.version());
            assertEquals(Arrays.asList("jre#94", "jdk#94"), attempts);
            assertEquals(selected.path(), java.resolveApplicationJava(app, null, required, null, "lowest", false).get().path());
        } finally {
            workspace.setConfigProperty("nuts.java.preferred", previousPreference);
            java.javaProviders().clear();
            java.javaProviders().addAll(providers);
        }
    }

    @Test
    void bytecodeFloorIncludesDependenciesAndIgnoresMultiReleaseOverlays(@TempDir Path dir) throws IOException {
        Path app = dir.resolve("app.jar");
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Multi-Release", "true");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(app), manifest)) {
            addClass(jar, "example/App.class", 52);
            addClass(jar, "META-INF/versions/21/example/App.class", 65);
        }
        Path dependency = dir.resolve("dependency.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(dependency))) {
            addClass(jar, "example/Dependency.class", 61);
        }
        assertEquals(NVersion.of("8"), JavaJarUtils.parseJarClassVersion(NPath.of(app)));
        try (InputStream stream = Files.newInputStream(app)) {
            assertEquals(NVersion.of("8"), JavaJarUtils.parseJarClassVersion(stream));
        }
        assertEquals(NVersion.of("17"), JavaJarUtils.resolveRuntimeBytecodeVersion(
                NPath.of(app), Collections.singletonList(NPath.of(dependency))));
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void discoversSymlinkedJavaHomeOnce(@TempDir Path dir) throws IOException {
        Path home = Files.createDirectory(dir.resolve("jdk"));
        Path bin = Files.createDirectory(home.resolve("bin"));
        Path probes = dir.resolve("probes");
        Path java = Files.write(bin.resolve("java"),
                ("#!/bin/sh\nprintf 'probe\\n' >> \"$(dirname \"$0\")/../../probes\"\n"
                        + "printf 'openjdk version \"94.0.2\"\\n'\n").getBytes(StandardCharsets.UTF_8));
        assertTrue(java.toFile().setExecutable(true));
        Files.createSymbolicLink(dir.resolve("alias"), home);

        NRuntimeDistribution[] found = NJavaSdkUtils.of().searchJdkLocations(NPath.of(dir));
        assertEquals(1, found.length);
        assertEquals("94.0.2", found[0].version());
        assertEquals(Collections.singletonList("probe"), Files.readAllLines(probes, StandardCharsets.UTF_8));
    }

    private NDescriptor importPom(String properties) {
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId>"
                + "<artifactId>demo</artifactId><version>1.0</version><properties>"
                + properties + "</properties></project>";
        return MavenUtils.of().parsePomXml(new ByteArrayInputStream(pom.getBytes(StandardCharsets.UTF_8)),
                NFetchMode.LOCAL, "pom.xml", null);
    }

    private void registerJava(Path dir, String version) throws IOException {
        Path home = dir.resolve(version);
        Path bin = Files.createDirectories(home.resolve("bin"));
        Files.createFile(bin.resolve(NOsFamily.current() == NOsFamily.WINDOWS ? "java.exe" : "java"));
        assertTrue(NRuntimeDistributionManager.of().addRuntimeDistribution(new NRuntimeDistributionImpl(
                NId.of("java#" + version), "test", NRuntimeDistribution.JAVA_PRODUCT_JDK, null,
                "java-test-" + version, home.toString(), version, null, 0)));
    }

    private void addClass(JarOutputStream jar, String name, int major) throws IOException {
        jar.putNextEntry(new JarEntry(name));
        DataOutputStream header = new DataOutputStream(jar);
        header.writeInt(0xcafebabe);
        header.writeShort(0);
        header.writeShort(major);
        jar.closeEntry();
    }

    @Test
    void mavenProfilePropertySelectsDependencyVersionForCurrentJava() {
        String pom = "<project><modelVersion>4.0.0</modelVersion>"
                + "<groupId>example</groupId><artifactId>term-demo</artifactId><version>1.0</version>"
                + "<profiles>"
                + "<profile><id>jline-java8</id><activation><jdk>[1.8,11)</jdk></activation>"
                + "<properties><jline.version>3.21.0</jline.version></properties></profile>"
                + "<profile><id>jline-java11plus</id><activation><jdk>[11,)</jdk></activation>"
                + "<properties><jline.version>3.30.13</jline.version></properties></profile>"
                + "</profiles>"
                + "<dependencies><dependency><groupId>org.jline</groupId><artifactId>jline</artifactId>"
                + "<version>${jline.version}</version></dependency></dependencies></project>";
        NDescriptor parsed = importPomWithRaw(pom);
        NDescriptor effective = NWorkspace.of().resolveEffectiveDescriptor(parsed);
        assertEquals(1, effective.dependencies().size());
        boolean java11 = CoreFilterUtils.acceptCondition(
                new net.thevpc.nuts.runtime.standalone.DefaultNEnvConditionBuilder()
                        .platform(Collections.singletonList("java#[11,)")).build(), true);
        assertEquals(java11 ? "3.30.13" : "3.21.0",
                effective.dependencies().get(0).version().toString());
    }

    @Test
    void extensionRuntimeConditionRejectsUnsupportedJava() {
        NEnvCondition tooNew = new net.thevpc.nuts.runtime.standalone.DefaultNEnvConditionBuilder()
                .platform(Collections.singletonList("java#[99,[")).build();
        assertFalse(CoreFilterUtils.acceptCondition(tooNew, true));
        NEnvCondition allJava = new net.thevpc.nuts.runtime.standalone.DefaultNEnvConditionBuilder()
                .platform(Collections.singletonList("java#8")).build();
        assertTrue(CoreFilterUtils.acceptCondition(allJava, true));
    }

    private NDescriptor importPomWithRaw(String xml) {
        return MavenUtils.of().parsePomXml(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),
                NFetchMode.LOCAL, "pom.xml", null);
    }

    @Test
    void extensionRuntimeGateChecksDescriptorJavaCondition() {
        NDescriptorBuilder futureBuilder = NDescriptorBuilder.of().id(NId.of("example:future-ext#1.0"));
        futureBuilder.condition().addPlatform("java#[99,[");
        NDescriptor future = futureBuilder.build();
        NDescriptorBuilder legacyBuilder = NDescriptorBuilder.of().id(NId.of("example:legacy-ext#1.0"));
        legacyBuilder.condition().addPlatform("java#1.8");
        NDescriptor legacy = legacyBuilder.build();
        net.thevpc.nuts.artifact.NDefinition futureDef = (net.thevpc.nuts.artifact.NDefinition)
                java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class[]{net.thevpc.nuts.artifact.NDefinition.class},
                        (proxy, method, args) -> {
                            if ("descriptor".equals(method.getName())) return future;
                            if (method.getReturnType() == boolean.class) return false;
                            return null;
                        });
        net.thevpc.nuts.artifact.NDefinition legacyDef = (net.thevpc.nuts.artifact.NDefinition)
                java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class[]{net.thevpc.nuts.artifact.NDefinition.class},
                        (proxy, method, args) -> {
                            if ("descriptor".equals(method.getName())) return legacy;
                            if (method.getReturnType() == boolean.class) return false;
                            return null;
                        });
        net.thevpc.nuts.runtime.standalone.extension.DefaultNWorkspaceExtensionModel model =
                new net.thevpc.nuts.runtime.standalone.extension.DefaultNWorkspaceExtensionModel(
                        NWorkspace.of(), Collections.emptyList());
        assertFalse(model.isExtensionRuntimeCompatible(futureDef));
        assertTrue(model.isExtensionRuntimeCompatible(legacyDef));
    }
}
