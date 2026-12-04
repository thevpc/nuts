package net.thevpc.nuts.core.test;

import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.platform.NStoreType;
import net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles;
import net.thevpc.nuts.runtime.standalone.workspace.config.compat.NBootJsonParser;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Since 1.2.0 workspace configuration files are written as TSON.
 */
public class TsonConfigFilesTest {

    @Test
    public void newWorkspaceWritesNoJsonConfigFiles() throws Exception {
        TestUtils.openNewMinTestWorkspace();
        Path ws = Paths.get(NWorkspace.of().workspaceLocation().toString());
        Assertions.assertTrue(Files.isRegularFile(ws.resolve(NConstants.Files.WORKSPACE_CONFIG_FILE_NAME)));
        Assertions.assertFalse(Files.exists(ws.resolve("nuts-workspace.json")));
        for (NStoreType t : new NStoreType[]{NStoreType.CONF, NStoreType.BIN}) {
            Path root = Paths.get(NPath.of(NStoreKey.of(t)).toString());
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> s = Files.walk(root)) {
                List<Path> json = s.filter(x -> x.getFileName().toString().endsWith(".json")).collect(Collectors.toList());
                Assertions.assertTrue(json.isEmpty(), "unexpected json config files : " + json);
            }
            try (Stream<Path> s = Files.walk(root)) {
                Assertions.assertTrue(s.anyMatch(x -> x.getFileName().toString().endsWith(".tson")), "no tson in " + root);
            }
        }
        // the pre-workspace boot loader must read what the runtime wrote
        String tson = new String(Files.readAllBytes(ws.resolve(NConstants.Files.WORKSPACE_CONFIG_FILE_NAME)));
        Map<String, Object> m = new NBootJsonParser(new StringReader(tson)).parseObject();
        Assertions.assertEquals(NWorkspace.of().uuid(), m.get("uuid"));
        Assertions.assertTrue(m.get("storeLocations") instanceof Map);
    }

    @Test
    public void legacyJsonWorkspaceIsStillReadable() throws Exception {
        TestUtils.openNewMinTestWorkspace();
        Path ws = Paths.get(NWorkspace.of().workspaceLocation().toString());
        String uuid = NWorkspace.of().uuid();
        List<String> repos = NWorkspace.of().repositories().stream().map(x -> x.name()).sorted().collect(Collectors.toList());
        Assertions.assertFalse(repos.isEmpty());
        // simulate a workspace created by nuts < 1.2.0 : json content under json names
        NPath conf = NPath.of(NStoreKey.ofConf());
        List<NPath> tsonFiles = conf.walk().filter(x -> x.name().endsWith(".tson")).toList();
        tsonFiles.add(NPath.of(ws.resolve(NConstants.Files.WORKSPACE_CONFIG_FILE_NAME)));
        for (NPath f : tsonFiles) {
            if (f.name().startsWith(".short-names-index")) {
                f.delete();
                continue;
            }
            Object o = CoreNConfigFiles.reader().read(f, Object.class);
            NPath legacy = f.resolveSibling(CoreNConfigFiles.legacyName(f.name()));
            net.thevpc.nuts.elem.NElementWriter.ofJson().write(o, legacy);
            f.delete();
        }
        Assertions.assertTrue(Files.isRegularFile(ws.resolve("nuts-workspace.json")));
        Assertions.assertFalse(Files.exists(ws.resolve(NConstants.Files.WORKSPACE_CONFIG_FILE_NAME)));

        TestUtils.openExistingTestWorkspace("-b", "-!k");
        Assertions.assertEquals(uuid, NWorkspace.of().uuid());
        // repositories are loaded from the legacy nuts-repository.json files
        Assertions.assertEquals(repos, NWorkspace.of().repositories().stream().map(x -> x.name()).sorted().collect(Collectors.toList()));
    }
}
