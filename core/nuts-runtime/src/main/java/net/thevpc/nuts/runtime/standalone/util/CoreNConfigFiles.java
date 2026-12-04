package net.thevpc.nuts.runtime.standalone.util;

import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.elem.NElementWriter;
import net.thevpc.nuts.io.NPath;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Workspace configuration files are stored as TSON (since 1.2.0).
 * <p>
 * Files are always written in TSON under their {@code .tson} name. Reading
 * prefers the {@code .tson} file and falls back to the legacy {@code .json}
 * sibling written by older versions (TSON being a superset of JSON, the same
 * reader handles both). Legacy files are never rewritten, so a workspace stays
 * usable by an older nuts version; they are only removed together with their
 * TSON counterpart.
 */
public final class CoreNConfigFiles {
    public static final String EXT = ".tson";
    public static final String LEGACY_EXT = ".json";

    private CoreNConfigFiles() {
    }

    /**
     * @param name config file name (ending with .tson)
     * @return the legacy (json) file name or null if the name is not a tson file name
     */
    public static String legacyName(String name) {
        if (name != null && name.endsWith(EXT)) {
            return name.substring(0, name.length() - EXT.length()) + LEGACY_EXT;
        }
        return null;
    }

    /**
     * @param actualName a file name found on disk
     * @param name       expected config file name (ending with .tson)
     * @return true if {@code actualName} is the config file or its legacy counterpart
     */
    public static boolean isConfigFileName(String actualName, String name) {
        if (actualName == null) {
            return false;
        }
        return actualName.equals(name) || actualName.equals(legacyName(name));
    }

    /**
     * @return the file to read : the tson file if it exists, else the legacy
     * json file if it exists, else the tson file.
     */
    public static NPath readable(NPath file) {
        if (file == null || file.isRegularFile()) {
            return file;
        }
        String legacy = legacyName(file.name());
        if (legacy != null) {
            NPath l = file.resolveSibling(legacy);
            if (l.isRegularFile()) {
                return l;
            }
        }
        return file;
    }

    public static Path readable(Path file) {
        if (file == null || Files.isRegularFile(file)) {
            return file;
        }
        String legacy = legacyName(file.getFileName().toString());
        if (legacy != null) {
            Path l = file.resolveSibling(legacy);
            if (Files.isRegularFile(l)) {
                return l;
            }
        }
        return file;
    }

    public static boolean exists(NPath file) {
        return readable(file).isRegularFile();
    }

    public static boolean exists(Path file) {
        return Files.isRegularFile(readable(file));
    }

    public static NElementReader reader() {
        return NElementReader.ofTson();
    }

    public static NElementWriter writer() {
        NElementWriter w = NElementWriter.ofTson();
        w.formatterPretty();
        return w;
    }

    public static <T> T read(NPath file, Class<T> type) {
        return reader().read(readable(file), type);
    }

    public static void write(Object value, NPath file) {
        writer().write(value, file);
    }

    public static String format(Object value) {
        return writer().formatPlain(value);
    }

    /**
     * deletes the config file and its legacy counterpart.
     *
     * @return true if any file was deleted
     */
    public static boolean delete(NPath file) {
        boolean deleted = false;
        if (file.isRegularFile()) {
            file.delete();
            deleted = true;
        }
        String legacy = legacyName(file.name());
        if (legacy != null) {
            NPath l = file.resolveSibling(legacy);
            if (l.isRegularFile()) {
                l.delete();
                deleted = true;
            }
        }
        return deleted;
    }
}
