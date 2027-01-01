package net.thevpc.nuts.runtime.standalone.xtra.ps;

import net.thevpc.nuts.io.NJavaProcessInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class NPsiJavaProcessInspectorTest {
    @Test
    void resolvesClasspathMainClassAndVersionFromJdkLayout(@TempDir Path tmp) throws Exception {
        Path home = tmp.resolve("jdk-21.0.2");
        Files.createDirectories(home);
        Files.write(home.resolve("release"), "IMPLEMENTOR=\"Test\"\nJAVA_VERSION=\"21.0.2\"\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String exe = home.resolve("bin").resolve("java").toString();
        NJavaProcessInfo info = NPsiJavaProcessInspector.inspect(4242, "java", "", new String[]{
                exe, "-Xmx2g", "-Dfoo=bar", "-cp", "/tmp/classes:/lib.jar", "com.example.Main", "--port", "8080"}, true);
        assertNotNull(info);
        assertEquals("com.example.Main", info.mainClass());
        assertFalse(info.jar());
        assertEquals("21.0.2", info.version());
        assertEquals(home.toString(), info.javaHome());
        assertTrue(info.jvmArgs().contains("-Xmx2g"));
    }

    @Test
    void resolvesJarModuleAndApplicationMetadata(@TempDir Path tmp) throws Exception {
        Path appJar = tmp.resolve("demo-2.3.0.jar");
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(appJar))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("META-INF/maven/com.example/demo/pom.properties"));
            zos.write("groupId=com.example\nartifactId=demo\nversion=2.3.0\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new java.util.zip.ZipEntry("com/example/Main.class"));
            zos.write(new byte[]{1, 2, 3});
            zos.closeEntry();
        }
        NJavaProcessInfo jar = NPsiJavaProcessInspector.inspect(-1, "java", "", new String[]{
                "java", "-jar", appJar.toString()});
        assertNotNull(jar);
        assertTrue(jar.jar());
        assertEquals("com.example:demo#2.3.0", jar.appId());
        assertEquals("demo", jar.appName());

        NJavaProcessInfo cp = NPsiJavaProcessInspector.inspect(-1, "java", "", new String[]{
                "java", "-XX:TieredStopAtLevel=1", "-cp", appJar + ":/tmp/other.jar", "com.example.Main"}, true);
        assertNotNull(cp);
        assertEquals("com.example:demo#2.3.0", cp.appId());
        assertEquals(java.util.Arrays.asList("-XX:TieredStopAtLevel=1"), cp.jvmArgs());

        NJavaProcessInfo module = NPsiJavaProcessInspector.inspect(-1, "java", "", new String[]{
                "java", "--module-path", "/opt/mods", "-m", "my.mod/com.example.Main"});
        assertNotNull(module);
        assertEquals("my.mod/com.example.Main", module.mainClass());
        assertNull(NPsiJavaProcessInspector.inspect(1, "bash", "/bin/bash", new String[]{"/bin/bash"}));
        assertNotNull(NPsiJavaProcessInspector.inspect(-1, "java", "java -cp /tmp demo.Main", null));
    }

    @Test
    void remoteInspectionDoesNotUseLocalProcPid(@TempDir Path tmp) throws Exception {
        Path home = tmp.resolve("jdk-17");
        Files.createDirectories(home);
        String exe = home.resolve("bin").resolve("java").toString();
        NJavaProcessInfo info = NPsiJavaProcessInspector.inspect(1, "java", "", new String[]{
                exe, "-cp", "/remote/app.jar", "remote.Main"}, false);
        assertNotNull(info);
        assertEquals("remote.Main", info.mainClass());
        assertEquals("17", info.version());
    }
}
