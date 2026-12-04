package net.thevpc.nuts.core.test;

import net.thevpc.nuts.artifact.NDescriptor;
import net.thevpc.nuts.artifact.NDescriptorParser;
import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.text.NDescriptorWriter;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Since 1.2.0 artifact descriptors ({@code .nuts} files, embedded {@code nuts.tson})
 * are written as TSON; legacy JSON descriptors remain readable.
 */
public class TsonDescriptorFilesTest {

    private static final String LEGACY_JSON = "{\n"
            + "  \"id\": \"org.example:demo#1.0\",\n"
            + "  \"packaging\": \"jar\",\n"
            + "  \"name\": \"demo\",\n"
            + "  \"dependencies\": [{\"groupId\": \"org.example\", \"artifactId\": \"lib\", \"version\": \"2.0\"}]\n"
            + "}";

    @Test
    public void descriptorIsWrittenAsTsonAndReadBack() throws Exception {
        TestUtils.openNewMinTestWorkspace();
        NDescriptor legacy = NDescriptorParser.of().parse(
                new ByteArrayInputStream(LEGACY_JSON.getBytes(StandardCharsets.UTF_8))).get();
        Assertions.assertEquals("org.example:demo#1.0", legacy.id().toString());

        Path dir = Files.createTempDirectory("nuts-desc");
        Path file = dir.resolve("demo-1.0" + NConstants.Files.DESCRIPTOR_FILE_EXTENSION);
        NDescriptorWriter.of().print(legacy, file);
        String written = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        TestUtils.println(written);
        Assertions.assertFalse(written.contains("\"id\":"), "descriptor still written as json : " + written);

        NDescriptor back = NDescriptorParser.of().parse(file).get();
        Assertions.assertEquals(legacy.id(), back.id());
        Assertions.assertEquals(legacy.packaging(), back.packaging());
        Assertions.assertEquals(legacy.dependencies().size(), back.dependencies().size());
        Assertions.assertEquals("org.example:lib#2.0", back.dependencies().get(0).toId().toString());
    }

    @Test
    public void embeddedDescriptorNames() throws Exception {
        TestUtils.openNewMinTestWorkspace();
        Assertions.assertEquals("nuts.tson", NConstants.Files.DESCRIPTOR_FILE_NAME);
        Path dir = Files.createTempDirectory("nuts-desc");
        // only a legacy nuts.json : still parsed
        Path legacy = dir.resolve(NConstants.Files.LEGACY_DESCRIPTOR_FILE_NAME);
        Files.write(legacy, LEGACY_JSON.getBytes(StandardCharsets.UTF_8));
        Assertions.assertEquals("org.example:demo#1.0", NDescriptorParser.of().parse(legacy).get().id().toString());
        // nuts.tson is detected as a nuts descriptor by its name
        Path tson = dir.resolve(NConstants.Files.DESCRIPTOR_FILE_NAME);
        NDescriptorWriter.of().print(NDescriptorParser.of().parse(legacy).get(), tson);
        Assertions.assertEquals("org.example:demo#1.0", NDescriptorParser.of().parse(tson).get().id().toString());
    }
}
