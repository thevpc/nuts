package net.thevpc.nuts.runtime.standalone.executor.java;

import net.thevpc.nuts.artifact.NDefinition;
import net.thevpc.nuts.artifact.NDescriptor;
import net.thevpc.nuts.artifact.NDescriptorBuilder;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.command.NFetchMode;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.runtime.standalone.DefaultNDescriptorBuilder;
import net.thevpc.nuts.runtime.standalone.repository.impl.maven.util.MavenUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies application-declared JVM options (nuts.jvmOptions) from POM/descriptors. */
public class AppJvmOptionsTest {
    @BeforeAll
    static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    @Test
    void readsQuotedOptionsAndAliasesFromDescriptorProperties() {
        NDescriptor d = new DefaultNDescriptorBuilder().id(NId.of("example:demo#1.0"))
                .setProperty("nuts.jvmOptions", "-XX:TieredStopAtLevel=1 -Dfoo=\"bar baz\" -Xmx256m")
                .build();
        assertEquals(Arrays.asList("-XX:TieredStopAtLevel=1", "-Dfoo=bar baz", "-Xmx256m"),
                JavaExecutorOptions.descriptorJvmOptions(defOf(d)));

        NDescriptor alias = new DefaultNDescriptorBuilder().id(NId.of("example:demo#1.0"))
                .setProperty("nuts.jvm-options", "-XX:+UseSerialGC -Dname=value")
                .build();
        assertEquals(Arrays.asList("-XX:+UseSerialGC", "-Dname=value"),
                JavaExecutorOptions.descriptorJvmOptions(defOf(alias)));
    }

    @Test
    void mavenPomPropertySurvivesPomImport() {
        String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId>"
                + "<artifactId>demo</artifactId><version>1.0</version><properties>"
                + "<nuts.jvmOptions>-XX:TieredStopAtLevel=1 -Xmx256m</nuts.jvmOptions>"
                + "</properties></project>";
        NDescriptor desc = MavenUtils.of().parsePomXml(
                new ByteArrayInputStream(pom.getBytes(StandardCharsets.UTF_8)),
                NFetchMode.LOCAL, "pom.xml", null);
        assertTrue(desc.properties().stream().anyMatch(p -> "nuts.jvmOptions".equals(p.name())),
                "the POM property is kept on the descriptor");
        assertEquals(Arrays.asList("-XX:TieredStopAtLevel=1", "-Xmx256m"),
                JavaExecutorOptions.descriptorJvmOptions(defOf(desc)));
        assertEquals(Collections.emptyList(),
                JavaExecutorOptions.descriptorJvmOptions(defOf(new DefaultNDescriptorBuilder().id(NId.of("example:demo#1.0")).build())));
    }

    private static NDefinition defOf(NDescriptor desc) {
        return (NDefinition) Proxy.newProxyInstance(
                AppJvmOptionsTest.class.getClassLoader(),
                new Class[]{NDefinition.class},
                (proxy, method, args) -> {
                    if ("descriptor".equals(method.getName())) {
                        return desc;
                    }
                    if (method.getReturnType() == boolean.class) {
                        return false;
                    }
                    return null;
                });
    }
}
