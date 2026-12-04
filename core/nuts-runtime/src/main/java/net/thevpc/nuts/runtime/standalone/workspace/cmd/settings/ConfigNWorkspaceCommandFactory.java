package net.thevpc.nuts.runtime.standalone.workspace.cmd.settings;

import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.command.NCommandConfig;
import net.thevpc.nuts.command.NCommandFactoryConfig;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.NWorkspaceCmdFactory;
import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.elem.NElementWriter;


import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.runtime.standalone.util.filters.CoreFilterUtils;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import net.thevpc.nuts.runtime.standalone.workspace.config.ConfigEventType;
import net.thevpc.nuts.log.NLog;
import net.thevpc.nuts.text.NMsg;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

public class ConfigNWorkspaceCommandFactory implements NWorkspaceCmdFactory {

    public ConfigNWorkspaceCommandFactory() {
    }

    protected NLog _LOG() {
            return NLog.of(ConfigNWorkspaceCommandFactory.class);
    }

    @Override
    public void configure(NCommandFactoryConfig config) {

    }

    @Override
    public int priority() {
        return Integer.MAX_VALUE;
    }

    @Override
    public String factoryId() {
        return "default";
    }

    @Override
    public NCommandConfig findCommand(String name) {
        NPath file = net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.readable(getCommandsFolder().resolve(name + NConstants.Files.NUTS_COMMAND_FILE_EXTENSION));
        if (file.exists()) {
            NCommandConfig c = net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.reader().read(file, NCommandConfig.class);
            if (c != null) {
                c.name(name);
                return c;
            }
        }
        return null;
    }

    @Override
    public List<NCommandConfig> findCommands() {
        return findCommands((Predicate<NCommandConfig>) null);
    }

    public NPath getStoreLocation() {
        return NPath.of(NStoreKey.ofBin(NWorkspace.of().apiId()));
    }

    private NPath getCommandsFolder() {
//        options = CoreNutsUtils.validate(options, ws);
        return getStoreLocation().resolve("cmd");
    }

    public void uninstallCommand(String name) {
//        options = CoreNutsUtils.validate(options, ws);
        NPath file = getCommandsFolder().resolve(name + NConstants.Files.NUTS_COMMAND_FILE_EXTENSION);
        if (net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.delete(file)) {
            NWorkspaceExt.of().getConfigModel().fireConfigurationChanged("command", ConfigEventType.MAIN);
        }
    }

    public void installCommand(NCommandConfig command) {
        NPath path = getCommandsFolder().resolve(command.name() + NConstants.Files.NUTS_COMMAND_FILE_EXTENSION);
        net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.write(command, path);
        NWorkspaceExt.of().getConfigModel().fireConfigurationChanged("command", ConfigEventType.MAIN);
    }

    public List<NCommandConfig> findCommands(NId id) {
        return findCommands(value -> CoreFilterUtils.matchesSimpleNameStaticVersion(value.owner(), id));
    }

    public List<NCommandConfig> findCommands(Predicate<NCommandConfig> filter) {
        List<NCommandConfig> all = new ArrayList<>();
        NPath storeLocation = getCommandsFolder();
        if (!storeLocation.isDirectory()) {
            //_LOG().level(Level.SEVERE).log(NMsg.jstyle("unable to locate commands. Invalid store locate {0}", storeLocation));
            return all;
        }
        String ext = NConstants.Files.NUTS_COMMAND_FILE_EXTENSION;
        String legacyExt = net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.legacyName(ext);
        storeLocation.stream().forEach(file -> {
            String fileName = file.name();
            String commandName = null;
            if (fileName.endsWith(ext)) {
                commandName = fileName.substring(0, fileName.length() - ext.length());
            } else if (fileName.endsWith(legacyExt)) {
                commandName = fileName.substring(0, fileName.length() - legacyExt.length());
                if (file.resolveSibling(commandName + ext).isRegularFile()) {
                    // legacy file shadowed by the tson one
                    commandName = null;
                }
            }
            if (commandName != null) {
                NCommandConfig c = null;
                try {
                    c = net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.reader().read(file, NCommandConfig.class);
                } catch (Exception ex) {
                    _LOG().log(NMsg.ofC("unable to parse %s", file).asFine(ex));
                    //
                }
                if (c != null) {
                    c.name(commandName);
                    if (filter == null || filter.test(c)) {
                        all.add(c);
                    }
                }
            }
        });
        return all;
    }
}
