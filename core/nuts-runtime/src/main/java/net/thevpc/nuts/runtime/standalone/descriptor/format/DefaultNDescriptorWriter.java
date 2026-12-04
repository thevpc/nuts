package net.thevpc.nuts.runtime.standalone.descriptor.format;

import net.thevpc.nuts.artifact.NDescriptor;
import net.thevpc.nuts.artifact.NDescriptorStyle;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.elem.NElementWriter;
import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.text.NDescriptorWriter;
import net.thevpc.nuts.io.NPrintStream;
import net.thevpc.nuts.runtime.standalone.format.DefaultObjectWriterBase;
import net.thevpc.nuts.util.*;
import net.thevpc.nuts.text.NText;
import net.thevpc.nuts.text.NTextCode;
import net.thevpc.nuts.text.NMsg;

import java.io.*;

@NScore(fixed = NScorable.DEFAULT_SCORE)
public class DefaultNDescriptorWriter extends DefaultObjectWriterBase<NDescriptorWriter> implements NDescriptorWriter {

    private boolean compact;
    private NDescriptorStyle descriptorStyle;

    public DefaultNDescriptorWriter() {
        super("descriptor-format");
    }

    public NDescriptorWriter ntf(boolean ntf) {
        super.ntf(ntf);
        return this;
    }

    @Override
    public NDescriptorStyle descriptorStyle() {
        return descriptorStyle;
    }

    @Override
    public NDescriptorWriter descriptorStyle(NDescriptorStyle descriptorStyle) {
        this.descriptorStyle = descriptorStyle;
        return this;
    }



    @Override
    public NDescriptorWriter compact() {
        return compact(true);
    }

    @Override
    public boolean isCompact() {
        return compact;
    }

    @Override
    public NDescriptorWriter compact(boolean compact) {
        this.compact = compact;
        return this;
    }

    @Override
    public boolean configureFirst(NCmdLine cmdLine) {
        return false;
    }

    private void formatManifest(NDescriptor desc, NPrintStream out) {
        if (desc == null) {
            return;
        }

        // MANIFEST.MF requires line wrapping at 72 characters
        // Continuation lines start with a space
        ManifestWriter writer = new ManifestWriter(out);

        // Required manifest version
        writer.writeAttribute("Manifest-Version", "1.0");

        // Standard JAR manifest attributes
        NId id = desc.id();
        if (id != null) {
            if (id.version() != null && !id.version().isBlank()) {
                writer.writeAttribute("Implementation-Version", id.version().value());
            }
            if (!NBlankable.isBlank(id.groupId())) {
                writer.writeAttribute("Implementation-Vendor-Id", id.groupId());
            }
            if (!NBlankable.isBlank(id.artifactId())) {
                writer.writeAttribute("Implementation-Title", id.artifactId());
                // Also write as Automatic-Module-Name
                String moduleName = !NBlankable.isBlank(id.groupId())
                    ? id.groupId() + "." + id.artifactId()
                    : id.artifactId();
                writer.writeAttribute("Automatic-Module-Name", moduleName);
            }
        }

        // Implementation-Vendor-Title from name
        String name = NStringUtils.stripToNull(desc.name());
        if (name != null) {
            writer.writeAttribute("Implementation-Vendor-Title", name);
        }

        // Main-Class from executor
        String mainClass = NStringUtils.stripToNull(extractMainClass(desc));
        if (mainClass != null) {
            writer.writeAttribute("Main-Class", mainClass);
        }

        // Nuts-specific attributes
        if (id != null) {
            writer.writeAttribute("Nuts-Id", id.toString());
        }

        if (name != null) {
            writer.writeAttribute("Nuts-Name", name);
        }

        String description = NStringUtils.stripToNull(desc.description());
        if (description != null) {
            writer.writeAttribute("Nuts-Description", description);
        }

        String genericName = NStringUtils.stripToNull(desc.genericName());
        if (genericName != null) {
            writer.writeAttribute("Nuts-Generic-Name", genericName);
        }

        String packaging = NStringUtils.stripToNull(desc.packaging());
        if (packaging != null) {
            writer.writeAttribute("Nuts-Packaging", packaging);
        }

        // Flags
        if (desc.flags() != null && !desc.flags().isEmpty()) {
            String flags = desc.flags().stream()
                .map(Object::toString)
                .collect(java.util.stream.Collectors.joining(" "));
            writer.writeAttribute("Nuts-Flags", flags);
        }

        // Categories
        if (desc.categories() != null && !desc.categories().isEmpty()) {
            String categories = String.join(" ", desc.categories());
            writer.writeAttribute("Nuts-Categories", categories);
        }

        // Icons
        if (desc.icons() != null && !desc.icons().isEmpty()) {
            String icons = String.join(" ", desc.icons());
            writer.writeAttribute("Nuts-Icons", icons);
        }

        // Dependencies (semicolon-separated)
        if (desc.dependencies() != null && !desc.dependencies().isEmpty()) {
            String dependencies = desc.dependencies().stream()
                .map(Object::toString)
                .collect(java.util.stream.Collectors.joining(";"));
            writer.writeAttribute("Nuts-Dependencies", dependencies);
        }

        // Properties
        if (desc.properties() != null) {
            for (net.thevpc.nuts.artifact.NDescriptorProperty prop : desc.properties()) {
                String propName = NStringUtils.stripToNull(prop.name());
                if (propName != null) {
                    String value = prop.value() != null ? prop.value().asString().orElse("") : "";
                    writer.writeAttribute("Nuts-Property-" + propName, value);
                }
            }
        }

        // End with blank line
        out.println();
    }

    private String extractMainClass(NDescriptor desc) {
        if (desc.executor() == null) {
            return null;
        }

        net.thevpc.nuts.artifact.NArtifactCall executor = desc.executor();
        if (executor.arguments() == null || executor.arguments().isEmpty()) {
            return null;
        }

        // Arguments are stored as two separate elements: "--main-class=" and the class name
        // --main-class= followed by the actual class name
        java.util.List<String> args = executor.arguments();
        for (int i = 0; i < args.size() - 1; i++) {
            String arg = args.get(i);
            if ("--main-class=".equals(arg)) {
                return args.get(i + 1);
            }
        }

        // checking  concatenated form "--main-class=ClassName" for compatibility
        for (String arg : args) {
            if (arg != null && arg.startsWith("--main-class=") && arg.length() > "--main-class=".length()) {
                return arg.substring("--main-class=".length());
            }
        }

        return null;
    }

    // Helper class to handle MANIFEST.MF line wrapping
    // JAR spec: lines must not exceed 72 bytes in UTF-8 encoding
    private static class ManifestWriter {
        private final NPrintStream out;
        private static final int MAX_LINE_BYTES = 72;

        public ManifestWriter(NPrintStream out) {
            this.out = out;
        }

        public void writeAttribute(String name, String value) {
            if (value == null || value.isEmpty()) {
                return;
            }

            String line = name + ": " + value;
            byte[] lineBytes = line.getBytes(java.nio.charset.StandardCharsets.UTF_8);

            if (lineBytes.length <= MAX_LINE_BYTES) {
                out.println(line);
            } else {
                // Write first line (up to 72 bytes)
                int firstLineEnd = findSplitPosition(line, MAX_LINE_BYTES);
                out.println(line.substring(0, firstLineEnd));

                // Write continuation lines (starting with space, up to 72 bytes each)
                int pos = firstLineEnd;
                while (pos < line.length()) {
                    // -1 byte for leading space
                    int chunkEnd = findSplitPosition(line.substring(pos), MAX_LINE_BYTES - 1);
                    out.println(" " + line.substring(pos, pos + chunkEnd));
                    pos += chunkEnd;
                }
            }
        }

        /**
         * Find the position to split a string so it doesn't exceed maxBytes in UTF-8.
         * Avoids splitting in the middle of a multi-byte character.
         */
        private int findSplitPosition(String str, int maxBytes) {
            if (str.isEmpty()) {
                return 0;
            }

            byte[] bytes = str.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (bytes.length <= maxBytes) {
                return str.length();
            }

            // Binary search for the right split position
            int left = 0;
            int right = str.length();
            int result = 0;

            while (left <= right) {
                int mid = (left + right) / 2;
                byte[] chunk = str.substring(0, mid).getBytes(java.nio.charset.StandardCharsets.UTF_8);

                if (chunk.length <= maxBytes) {
                    result = mid;
                    left = mid + 1;
                } else {
                    right = mid - 1;
                }
            }

            return result;
        }
    }


    private NElementWriter tsonWriter() {
        NElementWriter w = NElementWriter.ofTson();
        if (isCompact()) {
            w.formatterCompact();
        } else {
            w.formatterPretty();
        }
        return w;
    }

    @Override
    public void print(Object aValue, NPrintStream out) {
        NDescriptor desc=(NDescriptor) aValue;
        NDescriptorStyle s = descriptorStyle();
        if (s == null) {
            s = NDescriptorStyle.NUTS;
        }
        switch (s) {
            case NUTS: {
                // descriptors are written in TSON since 1.2.0 (TSON being a
                // superset of JSON, legacy json descriptors are still readable)
                if (isNtf()) {
                    ByteArrayOutputStream os = new ByteArrayOutputStream();
                    tsonWriter().write(desc, os);
                    NTextCode r = NText.ofCode("tson", os.toString());
                    out.print(r);
                } else {
                    tsonWriter().write(desc, out);
                }
                break;
            }
            case MANIFEST: {
                formatManifest(desc, out);
                break;
            }
            case MAVEN: {
                throw new NUnsupportedOperationException(NMsg.ofC("formatting descriptor in %s format is not yet implemented yet, your help is more than welcome", s));
            }
        }
    }

}
