package net.thevpc.nuts.runtime.standalone.workspace.cmd.settings.clinfo;

import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.elem.NElementWriter;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.platform.NPlatformHome;
import net.thevpc.nuts.util.NStringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.thevpc.nuts.io.NPath;
import java.util.function.Supplier;

public class NCliInfo {
    public static Map<String, String> loadConfigMap() {
        return loadConfigMap(getConfigFile());
    }

    public static Map<String, String> loadConfigMap(Path userConfig) {
        Map m = null;
        if (!Files.exists(userConfig) && userConfig.equals(getConfigFile())) {
            // created by nuts before 1.2.0 (or by the installer)
            userConfig = getLegacyConfigFile();
        }
        if (Files.exists(userConfig)) {
            try {
                m = net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.reader().read(NPath.of(userConfig), Map.class);
            } catch (Exception ex) {/*IGNORE*/
            }
            if (m != null) {
                return m;
            }
        }
        return new LinkedHashMap<>();
    }

    public static String loadVar(String name, Supplier<String> generator) {
        return loadVar(getConfigFile(), name, generator);
    }

    public static String loadVar(Path userConfig, String name, Supplier<String> generator) {
        Map<String, String> m = loadConfigMap(userConfig);
        String _uuid = NStringUtils.stripToNull(m.get(name));
        if (!NBlankable.isBlank(_uuid)) {
            return _uuid;
        } else {
            String varVal = null;
            if (generator != null) {
                varVal = generator.get();
                if (varVal != null) {
                    m.put(name, varVal);
                    try {
                        net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.write(m, NPath.of(userConfig));
                    } catch (Exception ex) {
                        //ignore
                    }
                }
            }
            return varVal;
        }
    }

    public static String saveVar(String name, String value) {
        return saveVar(getConfigFile(), name, value);
    }

    public static String saveVar(Path userConfig, String name, String value) {
        Map<String, String> m = loadConfigMap(userConfig);
        String old = NStringUtils.stripToNull(m.get(name));
        value = NStringUtils.stripToNull(value);
        if (!Objects.equals(old, value)) {
            if (value == null) {
                m.remove(name);
            } else {
                m.put(name, value);
            }
            try {
                net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.write(m, NPath.of(userConfig));
            } catch (Exception ex) {
                //ignore
            }
        }
        return old;
    }

    public static String loadCliId() {
        return loadCliId(true);
    }

    public static String loadCliId(boolean auto) {
        return loadVar("user", auto ? () -> UUID.randomUUID().toString() : null);
    }

    public static String saveCliId(String value) {
        return saveVar("user", value);
    }

    private static Path getConfigFile() {
        return Paths.get(NPlatformHome.USER.home()).resolve(".nuts-user-config.tson");
    }

    private static Path getLegacyConfigFile() {
        return Paths.get(NPlatformHome.USER.home()).resolve(".nuts-user-config");
    }
}
