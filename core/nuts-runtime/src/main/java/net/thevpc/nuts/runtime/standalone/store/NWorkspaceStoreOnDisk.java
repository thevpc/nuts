package net.thevpc.nuts.runtime.standalone.store;

import net.thevpc.nuts.*;
import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.concurrent.NLock;
import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.core.NWorkspaceOptionsConfig;
import net.thevpc.nuts.elem.NDescribables;
import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.elem.NElementWriter;
import net.thevpc.nuts.pipeline.NIterator;
import net.thevpc.nuts.pipeline.NIteratorBuilder;
import net.thevpc.nuts.platform.NStoreType;
import net.thevpc.nuts.core.NRepository;
import net.thevpc.nuts.core.NRepositoryConfig;
import net.thevpc.nuts.text.NDescriptorWriter;
import net.thevpc.nuts.io.NIOException;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.io.NPathOption;
import net.thevpc.nuts.io.NPathPermission;
import net.thevpc.nuts.log.NLog;

import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.runtime.standalone.id.util.CoreNIdUtils;
import net.thevpc.nuts.runtime.standalone.concurrent.NWorkspaceLockUtils;
import net.thevpc.nuts.runtime.standalone.io.util.CoreIOUtils;
import net.thevpc.nuts.runtime.standalone.io.util.FolderObjectIterator;
import net.thevpc.nuts.runtime.standalone.io.util.NAtomicFileWriter;
import net.thevpc.nuts.runtime.standalone.repository.impl.main.DefaultNInstalledRepository;
import net.thevpc.nuts.runtime.standalone.repository.impl.main.InstallInfoConfig;
import net.thevpc.nuts.runtime.standalone.repository.index.NanoDBNIdSerializer;
import net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles;
import net.thevpc.nuts.runtime.standalone.util.CoreNConstants;
import net.thevpc.nuts.runtime.standalone.util.CoreNUtils;
import net.thevpc.nuts.runtime.standalone.workspace.config.*;
import net.thevpc.nuts.runtime.standalone.workspace.config.compat.CompatUtils;
import net.thevpc.nuts.runtime.standalone.workspace.config.compat.NVersionCompat;
import net.thevpc.nuts.runtime.standalone.xtra.expr.StringTokenizerUtils;
import net.thevpc.nuts.runtime.standalone.xtra.nanodb.NanoDB;
import net.thevpc.nuts.runtime.standalone.xtra.nanodb.file.NanoDBOnDisk;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.*;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Function;

public class NWorkspaceStoreOnDisk extends AbstractNWorkspaceStore {
    private NanoDB db;
    private NanoDB cacheb;

    public NWorkspaceStoreOnDisk() {
    }

    @Override
    public NanoDB cacheDB() {
        if (cacheb == null) {
            cacheb = new NanoDBOnDisk(
                    NPath.of(NStoreKey.ofCache(
                            NWorkspace.of().apiId().builder().version("SHARED").build()
                            )
                    ).resolve("cachedb").toFile().get()
            );
            cacheb.getSerializers().setSerializer(NId.class, () -> new NanoDBNIdSerializer());
        }
        return cacheb;
    }

    @Override
    public NanoDB varDB() {
        if (db == null) {
            db = new NanoDBOnDisk(
                    NPath.of(NStoreKey.ofVar(
                            NWorkspace.of().apiId().builder().version("SHARED").build()
                    )).resolve("vardb").toFile().get()
            );
            db.getSerializers().setSerializer(NId.class, () -> new NanoDBNIdSerializer());
        }
        return db;
    }

    @Override
    public boolean isValidWorkspaceFolder() {
        Path file = NWorkspace.of().workspaceLocation().toPath().get().resolve(NConstants.Files.WORKSPACE_CONFIG_FILE_NAME);
        return CoreNConfigFiles.exists(file);
    }

    @Override
    public NWorkspaceConfigBoot loadWorkspaceConfigBoot() {
        return loadWorkspaceConfigBoot(NWorkspace.of().workspaceLocation());
    }


    @Override
    public void saveWorkspaceConfigBoot(NWorkspaceConfigBoot value) {
        NPath file = NWorkspace.of().workspaceLocation().resolve(NConstants.Files.WORKSPACE_CONFIG_FILE_NAME);
        withConfigLock(file, () -> {
            NWorkspaceConfigBoot toSave = value;
            if (CoreNConfigFiles.exists(file)) {
                try {
                    NWorkspaceConfigBoot current = loadWorkspaceConfigBoot(NWorkspace.of().workspaceLocation());
                    if (current != null
                            && !NBlankable.isBlank(current.getUuid())
                            && !NBlankable.isBlank(value.getUuid())
                            && !current.getUuid().equals(value.getUuid())) {
                        // Another process created (or re-created) this workspace
                        // while this instance was running. Never let a stale
                        // instance overwrite the identity and layout of the
                        // workspace that is actually stored on disk.
                        toSave = value.copy();
                        toSave.setUuid(current.getUuid());
                        toSave.setName(current.getName());
                        toSave.setWorkspace(current.getWorkspace());
                        toSave.setStoreStrategy(current.getStoreStrategy());
                        toSave.setRepositoryStoreStrategy(current.getRepositoryStoreStrategy());
                        toSave.setStoreLayout(current.getStoreLayout());
                        toSave.setStoreLocations(current.getStoreLocations());
                        toSave.setHomeLocations(current.getHomeLocations());
                    }
                } catch (RuntimeException ex) {
                    // An unreadable existing config will simply be replaced.
                }
            }
            storeObject(toSave, file.toString());
        });
    }

    @Override
    public void saveConfigSecurity(NWorkspaceConfigSecurity value) {
        NPath configVersionSpecificLocation = NPath.of(NStoreKey.ofConf(NWorkspace.of().apiId()));
        NPath file = configVersionSpecificLocation.resolve(CoreNConstants.Files.WORKSPACE_SECURITY_CONFIG_FILE_NAME);
        withConfigLock(file, () -> storeObject(value, file.toString()));
    }

    @Override
    public void saveConfigMain(NWorkspaceConfigMain value) {
        NPath configVersionSpecificLocation = NPath.of(NStoreKey.ofConf(NWorkspace.of().apiId()));
        NPath file = configVersionSpecificLocation.resolve(CoreNConstants.Files.WORKSPACE_MAIN_CONFIG_FILE_NAME);
        withConfigLock(file, () -> storeObject(value, file.toString()));
    }

    @Override
    public void saveConfigApi(NWorkspaceConfigApi value) {
        NPath apiVersionSpecificLocation = NPath.of(NStoreKey.ofConf(NWorkspace.of().apiId()));
        NPath afile = apiVersionSpecificLocation.resolve(NConstants.Files.API_BOOT_CONFIG_FILE_NAME);
        withConfigLock(afile, () -> storeObject(value, afile.toString()));
    }

    @Override
    public void saveConfigRuntime(NWorkspaceConfigRuntime value) {
        NWorkspace workspace = NWorkspace.of();
        NPath conf = NPath.of(NStoreKey.ofConf())
                .resolve(NConstants.Folders.ID).resolve(workspace.getDefaultIdBasedir(workspace.runtimeId()));
        NPath file = conf.resolve(NConstants.Files.RUNTIME_BOOT_CONFIG_FILE_NAME);
        withConfigLock(file, () -> storeObject(value, file.toString()));
    }

    private void withConfigLock(NPath file, Runnable runnable) {
        NWorkspaceLockUtils.withLock(
                NWorkspaceLockUtils.workspaceLock("workspace-config", NWorkspaceLockUtils.SHORT_LEASE),
                NWorkspaceLockUtils.SHORT_TIMEOUT,
                () -> NWorkspaceLockUtils.withLock(
                        NWorkspaceLockUtils.companionLock(file, NWorkspaceLockUtils.SHORT_LEASE),
                        NWorkspaceLockUtils.SHORT_TIMEOUT,
                        runnable
                )
        );
    }

    private <T> T callWithConfigLock(NPath file, Callable<T> callable) {
        return NWorkspaceLockUtils.withLock(
                NWorkspaceLockUtils.workspaceLock("workspace-config", NWorkspaceLockUtils.SHORT_LEASE),
                NWorkspaceLockUtils.SHORT_TIMEOUT,
                () -> NWorkspaceLockUtils.withLock(
                        NWorkspaceLockUtils.companionLock(file, NWorkspaceLockUtils.SHORT_LEASE),
                        NWorkspaceLockUtils.SHORT_TIMEOUT,
                        callable
                )
        );
    }

    public void storeObject(Object anyObject, String file) {
        CoreNConfigFiles.write(anyObject, NPath.of(file));
    }

    public NWorkspaceConfigBoot loadWorkspaceConfigBoot(NPath workspacePath) {
        Path file = CoreNConfigFiles.readable(workspacePath.toPath().get().resolve(NConstants.Files.WORKSPACE_CONFIG_FILE_NAME));
        byte[] bytes = CompatUtils.readAllBytes(file);
        if (bytes == null) {
            return null;
        }
        try {
            Map<String, Object> a_config0 = CoreNConfigFiles.reader().read(bytes, Map.class);
            NVersion version = NVersion.get((String) a_config0.get("configVersion")).onBlankEmpty().orNull();
            if (version == null) {
                version = NVersion.get((String) a_config0.get("createApiVersion")).onBlankEmpty().orNull();
                if (version == null) {
                    version = Nuts.version();
                }
            }
            return NVersionCompat.of(version).parseConfig(bytes);
        } catch (Exception ex) {
            _LOG()
                    .log(NMsg.ofC("erroneous workspace config file. Unable to load file %s : %s",
                            file, ex).asError(ex));
            throw new NIOException(NMsg.ofC("unable to load config file %s", file), ex);
        }
    }

    @Override
    public NWorkspaceConfigApi loadConfigApi(NId apiId) {
        NWorkspace workspace = NWorkspace.of();
        if (apiId == null) {
            apiId = workspace.apiId();
        }
        NPath path = NPath.of(NStoreKey.ofConf(apiId))
                .resolve(NConstants.Files.API_BOOT_CONFIG_FILE_NAME);
        byte[] bytes = CompatUtils.readAllBytes(CoreNConfigFiles.readable(path));
        NWorkspaceConfigApi c = bytes == null ? null : CoreNConfigFiles.reader().read(bytes, NWorkspaceConfigApi.class);
//        if (c != null) {
//            c.setApiVersion(getApiVersion());
//        }
        return c;
    }

    @Override
    public NWorkspaceConfigRuntime loadConfigRuntime() {
        NWorkspace workspace = NWorkspace.of();
        NPath path = NPath.of(NStoreKey.ofConf(workspace.runtimeId()))
                .resolve(NConstants.Files.RUNTIME_BOOT_CONFIG_FILE_NAME);
        byte[] bytes = CompatUtils.readAllBytes(CoreNConfigFiles.readable(path));
        NWorkspaceConfigRuntime c = bytes == null ? null : CoreNConfigFiles.reader().read(bytes, NWorkspaceConfigRuntime.class);
        return c;
    }

    @Override
    public NWorkspaceConfigSecurity loadConfigSecurity(NId apiId) {
        NWorkspace workspace = NWorkspace.of();
        if (apiId == null) {
            apiId = workspace.apiId();
        }
        NPath path = NPath.of(NStoreKey.ofConf(apiId))
                .resolve(CoreNConstants.Files.WORKSPACE_SECURITY_CONFIG_FILE_NAME);
        byte[] bytes = CompatUtils.readAllBytes(CoreNConfigFiles.readable(path));
        NWorkspaceConfigSecurity c = bytes == null ? null : CoreNConfigFiles.reader().read(bytes, NWorkspaceConfigSecurity.class);
        return c;
    }

    @Override
    public NWorkspaceConfigMain loadConfigMain(NId apiId) {
        NWorkspace workspace = NWorkspace.of();
        if (apiId == null) {
            apiId = workspace.apiId();
        }
        NPath path = NPath.of(NStoreKey.ofConf(apiId))
                .resolve(CoreNConstants.Files.WORKSPACE_MAIN_CONFIG_FILE_NAME);
        byte[] bytes = CompatUtils.readAllBytes(CoreNConfigFiles.readable(path));
        NWorkspaceConfigMain c = bytes == null ? null : CoreNConfigFiles.reader().read(bytes, NWorkspaceConfigMain.class);
        return c;
    }

    @Override
    public boolean saveRepoConfig(NRepository repository, NRepositoryConfig config) {
        NPath file = repository.config().storeLocation().resolve(NConstants.Files.REPOSITORY_CONFIG_FILE_NAME);
        return callWithConfigLock(file, () -> {
            boolean created = false;
            if (!file.exists()) {
                created = true;
            }
            repository.config().storeLocation().mkdirs();
            CoreNConfigFiles.write(config, file);
            return created;
        });
    }

    @Override
    public NRepositoryConfig loadRepoConfig(String location, String name) {
        NWorkspace workspace = NWorkspace.of();
        NPath file = CoreNConfigFiles.readable(NPath.of(location).resolve(NConstants.Files.REPOSITORY_CONFIG_FILE_NAME));
        NRepositoryConfig conf = null;
        if (file.isRegularFile() && file.permissions().contains(NPathPermission.CAN_READ)) {
            byte[] bytes = file.readBytes();
            try {
                Map<String, Object> a_config0 = CoreNConfigFiles.reader().read(bytes, Map.class);
                NVersion version = NVersion.get((String) a_config0.get("configVersion")).orNull();
                if (version == null || version.isBlank()) {
                    version = workspace.apiVersion();
                }
                int buildNumber = CoreNUtils.getApiVersionOrdinalNumber(version);
                if (buildNumber < 506) {

                }
                conf = CoreNConfigFiles.reader().read(file, NRepositoryConfig.class);
            } catch (RuntimeException ex) {
                if (workspace.bootOptions().recover().orElse(false)) {
                    onLoadRepositoryError(file, name, null, ex);
                } else {
                    throw ex;
                }
            }
        }
        return conf;
    }

    private void onLoadRepositoryError(NPath file, String name, String uuid, Throwable ex) {
        NWorkspace workspace = NWorkspace.of();
        if (workspace.isReadOnly()) {
            throw new NIOException(NMsg.ofC("error loading repository %s", file), ex);
        }
        String fileName = "nuts-repository" + (name == null ? "" : ("-") + name) + (uuid == null ? "" : ("-") + uuid) + "-" + Instant.now().toString();
        _LOG().log(
                NMsg.ofC("erroneous repository config file. Unable to load file %s : %s", file, ex).asError());
        NPath logError = NPath.of(NStoreKey.ofLog(workspace.apiId()))
                .resolve("invalid-config");
        try {
            logError.mkParentDirs();
        } catch (Exception ex1) {
            throw new NIOException(NMsg.ofC("unable to log repository error while loading config file %s : %s", file, ex1), ex);
        }
        NPath newfile = logError.resolve(fileName + "-" + file.name());
        _LOG()
                .log(NMsg.ofC("erroneous repository config file will be replaced by a fresh one. Old config is copied to %s", newfile).asError());
        try {
            Files.move(file.toPath().get(), newfile.toPath().get());
        } catch (IOException e) {
            throw new NIOException(NMsg.ofC("nable to load and re-create repository config file %s : %s", file, e), ex);
        }

        try (PrintStream o = new PrintStream(logError.resolve(fileName + ".error").outputStream())) {
            o.printf("workspace.path:%s%n", workspace.workspaceLocation());
            o.printf("repository.path:%s%n", file);
            o.printf("workspace.options:%s%n", workspace.bootOptions().toCmdLine(new NWorkspaceOptionsConfig().compact(false)));
            for (NStoreType storeType : NStoreType.values()) {
                o.printf("location." + storeType.id() + ":%s%n", NPath.of(NStoreKey.of(storeType)));
            }
            o.printf("java.class.path:%s%n", System.getProperty("java.class.path"));
            o.println();
            ex.printStackTrace(o);
        } catch (Exception ex2) {
            //ignore
        }
    }

    @Override
    public void saveInstallInfoConfig(InstallInfoConfig installInfoConfig) {
        NPath path = NPath.of(NStoreKey.ofConf(installInfoConfig.getId())).resolve(DefaultNInstalledRepository.NUTS_INSTALL_FILE);
        NWorkspaceLockUtils.withLock(
                NWorkspaceLockUtils.idLock(installInfoConfig.getId(), DefaultNInstalledRepository.NUTS_INSTALL_FILE, NWorkspaceLockUtils.SHORT_LEASE),
                NWorkspaceLockUtils.SHORT_TIMEOUT,
                () -> CoreNConfigFiles.write(installInfoConfig, path)
        );
        updateShortNameIndex(installInfoConfig.getId(), true);
    }

    @Override
    public Iterator<NVersion> searchInstalledVersions(NId id) {
//        NWorkspace workspace = NWorkspace.of();
        NPath installFolder
                = NPath.of(NStoreKey.ofConf(id.builder().version("ANY").build())).parent();
        if (installFolder.isDirectory()) {
            final NVersionFilter filter0 = id.version().toFilter();
            return NIteratorBuilder.of(installFolder.stream().iterator())
                    .map(NFunction.of(
                            new Function<NPath, NVersion>() {
                                @Override
                                public NVersion apply(NPath folder) {
                                    if (folder.isDirectory()
                                            && CoreNConfigFiles.exists(folder.resolve(DefaultNInstalledRepository.NUTS_INSTALL_FILE))) {
                                        NVersion vv = NVersion.get(folder.name()).get();
                                        if (filter0.acceptVersion(vv)) {
                                            return vv;
                                        }
                                    }
                                    return null;
                                }
                            }).withDescription(NDescribables.ofDesc("FileToVersion")))
                    .notNull().iterator();
        } else {
            //ok.sort((a, b) -> CoreVersionUtils.compareVersions(a, b));
            return NIterator.ofEmpty();
        }
    }

    @Override
    public Iterator<InstallInfoConfig> searchInstalledVersions() {
        NPath rootFolder = NPath.of(NStoreKey.ofConf()).resolve(NConstants.Folders.ID);
        return new FolderObjectIterator<InstallInfoConfig>("InstallInfoConfig",
                rootFolder,
                null, -1, new FolderObjectIterator.FolderIteratorModel<InstallInfoConfig>() {
            @Override
            public boolean isObjectFile(NPath pathname) {
                // a legacy file is only considered when there is no tson file next to it
                return pathname.name().equals(DefaultNInstalledRepository.NUTS_INSTALL_FILE)
                        || (CoreNConfigFiles.isConfigFileName(pathname.name(), DefaultNInstalledRepository.NUTS_INSTALL_FILE)
                        && !pathname.resolveSibling(DefaultNInstalledRepository.NUTS_INSTALL_FILE).isRegularFile());
            }

            @Override
            public InstallInfoConfig parseObject(NPath path) {
                try {
                    InstallInfoConfig u = CoreNConfigFiles.reader().read(path, InstallInfoConfig.class);
                    if (u != null && u.getId() != null) {
                        return loadInstallInfoConfig(u.getId());
                    }
                } catch (Exception ex) {
                    _LOG()
                            .log(NMsg.ofC("unable to parse %s", path).asError(ex));
                }
                return null;
            }
        }
        );
    }

    @Override
    public void deleteInstallInfoConfig(NId id) {
        NWorkspaceLockUtils.withLock(
                NWorkspaceLockUtils.idLock(id, DefaultNInstalledRepository.NUTS_INSTALL_FILE, NWorkspaceLockUtils.SHORT_LEASE),
                NWorkspaceLockUtils.SHORT_TIMEOUT,
                () -> remove(id, DefaultNInstalledRepository.NUTS_INSTALL_FILE)
        );
        updateShortNameIndex(id, false);
    }

    public void remove(NId id, String name) {
        CoreNConfigFiles.delete(getPath(id, name));
    }

    public NPath getPath(NId id, String name) {
        return NPath.of(NStoreKey.ofConf(id)).resolve(name);
    }

    @Override
    public InstallInfoConfig loadInstallInfoConfig(NId id) {
        CoreNIdUtils.checkShortId(id);
        NWorkspace workspace = NWorkspace.of();
        NPath path = CoreNConfigFiles.readable(getPath(id, DefaultNInstalledRepository.NUTS_INSTALL_FILE));
//        if (id == null) {
//            path = getPath(id, NUTS_INSTALL_FILE);
//        }
        if (path.isRegularFile()) {
            InstallInfoConfig c = NWorkspaceLockUtils.idLock(
                            id, DefaultNInstalledRepository.NUTS_INSTALL_FILE, NWorkspaceLockUtils.SHORT_LEASE)
                    .callWith(
                            () -> CoreNConfigFiles.reader().read(path, InstallInfoConfig.class),
                            CoreNUtils.LOCK_TIME, CoreNUtils.LOCK_TIME_UNIT
                    ).orNull();
            if (c != null) {
                boolean changeStatus = false;
                NVersion v = c.getConfigVersion();
                if (NBlankable.isBlank(v)) {
                    c.setInstalled(true);
                    c.configVersion(NVersion.get("0.5.8").get()); //last version before 0.6
                    changeStatus = true;
                }
                NId idOk = c.getId();
                if (idOk == null) {
                    if (id != null) {
                        c.setId(id);
                        changeStatus = true;
                    } else {
                        NId idOk2 = pathToId(path);
                        if (idOk2 != null) {
                            c.setId(idOk2);
                            changeStatus = true;
                        } else {
                            return null;
                        }
                    }
                }
                if (changeStatus && !workspace.isReadOnly()) {
                    NLock.ofPath(path).runWith(() -> {
                                _LOG()
                                        .log(NMsg.ofC("install-info upgraded %s", path).asConfig());
                                c.configVersion(workspace.apiVersion());
                                CoreNConfigFiles.write(c, getPath(c.getId(), DefaultNInstalledRepository.NUTS_INSTALL_FILE));
                            },
                            CoreNUtils.LOCK_TIME, CoreNUtils.LOCK_TIME_UNIT
                    );
                }
            }
            return c;
        }
        return null;
    }

    public NId pathToId(NPath path) {
        NPath rootFolder = NPath.of(NStoreKey.ofConf()).resolve(NConstants.Folders.ID);
        String p = path.toString().substring(rootFolder.toString().length());
        List<String> split = StringTokenizerUtils.split(p, "/\\");
        if (split.size() >= 4) {
            return NIdBuilder.of()
                    .groupId(String.join(".", split.subList(0, split.size() - 3)))
                    .artifactId(split.get(split.size() - 3))
                    .version(split.get(split.size() - 2)).build();

        }
        return null;
    }

    @Override
    public Iterator<NId> searchInstalledIdsByShortName(String shortName) {
        String key = shortNameKey(shortName);
        Map<String, Set<String>> index = readShortNameIndex();
        Set<String> ids = index == null ? null : index.get(key);
        if (ids == null || ids.isEmpty()) {
            return java.util.Collections.emptyIterator();
        }
        List<NId> result = new ArrayList<>(ids.size());
        for (String s : ids) {
            NId id = NId.get(s).orNull();
            if (id != null && CoreNConfigFiles.exists(getPath(id, DefaultNInstalledRepository.NUTS_INSTALL_FILE))) {
                result.add(id);
            }
        }
        return result.iterator();
    }

    private NPath shortNameIndexPath() {
        return NPath.of(NStoreKey.ofConf()).resolve(".short-names-index.tson");
    }

    private Map<String, Set<String>> readShortNameIndex() {
        Map<String, Set<String>> index = readShortNameIndexOrNull();
        if (index != null) {
            return index;
        }
        try {
            return NWorkspaceLockUtils.withLock(
                    NWorkspaceLockUtils.workspaceLock("short-names-index", NWorkspaceLockUtils.SHORT_LEASE),
                    NWorkspaceLockUtils.SHORT_TIMEOUT,
                    () -> {
                        Map<String, Set<String>> again = readShortNameIndexOrNull();
                        if (again != null) {
                            return again;
                        }
                        Map<String, Set<String>> built = buildShortNameIndex();
                        try {
                            writeShortNameIndex(built);
                        } catch (Exception ex) {
                            _LOG().log(NMsg.ofC("unable to write short name index : %s", ex).asFineFail(ex));
                        }
                        return built;
                    }
            );
        } catch (Exception ex) {
            _LOG().log(NMsg.ofC("unable to build short name index : %s", ex).asFineFail(ex));
            return buildShortNameIndex();
        }
    }

    private Map<String, Set<String>> readShortNameIndexOrNull() {
        // a legacy (json) index is never read : it is rebuilt from install information
        NPath path = shortNameIndexPath();
        if (path.isRegularFile()) {
            try {
                Object raw = CoreNConfigFiles.reader().read(path, Map.class);
                Map<String, Set<String>> index = new LinkedHashMap<>();
                if (raw instanceof Map) {
                    for (Map.Entry<?, ?> e : ((Map<?, ?>) raw).entrySet()) {
                        if (e.getKey() == null) {
                            continue;
                        }
                        String key = String.valueOf(e.getKey());
                        if (key.startsWith("\u0000")) {
                            // reserved entry (older index metadata)
                            continue;
                        }
                        Set<String> ids = new LinkedHashSet<>();
                        Object value = e.getValue();
                        if (value instanceof Collection) {
                            for (Object o : (Collection<?>) value) {
                                if (o != null) {
                                    ids.add(String.valueOf(o));
                                }
                            }
                        } else if (value != null) {
                            ids.add(String.valueOf(value));
                        }
                        if (!ids.isEmpty()) {
                            index.put(key, ids);
                        }
                    }
                }
                return index;
            } catch (Exception ex) {
                // a damaged/mid-write index is simply rebuilt from install information
                _LOG().log(NMsg.ofC("unable to read short name index %s : %s", path, ex).asFineFail(ex));
            }
        }
        return null;
    }

    private Map<String, Set<String>> buildShortNameIndex() {
        Map<String, Set<String>> index = new LinkedHashMap<>();
        NPath root = NPath.of(NStoreKey.ofConf()).resolve(NConstants.Folders.ID);
        if (!root.isDirectory()) {
            return index;
        }
        // read the id from the install-info *path* instead of loading every
        // InstallInfoConfig : loading acquires the per-id lock and would
        // deadlock with an installer that holds it while waiting for this
        // index lock.
        String rootPath = root.toString();
        for (NPath path : root.walk().toList()) {
            if (!path.isRegularFile() || !CoreNConfigFiles.isConfigFileName(path.name(), DefaultNInstalledRepository.NUTS_INSTALL_FILE)) {
                continue;
            }
            if (!DefaultNInstalledRepository.NUTS_INSTALL_FILE.equals(path.name())
                    && path.resolveSibling(DefaultNInstalledRepository.NUTS_INSTALL_FILE).isRegularFile()) {
                // legacy file shadowed by the tson one
                continue;
            }
            NId id = null;
            try {
                InstallInfoConfig info = CoreNConfigFiles.reader().read(path, InstallInfoConfig.class);
                if (info != null) {
                    id = info.getId();
                }
            } catch (Exception ex) {
                // a concurrently written file : fall back to the path derived id
            }
            if (id == null) {
                String relative = path.toString();
                if (relative.startsWith(rootPath)) {
                    relative = relative.substring(rootPath.length());
                }
                List<String> segments = StringTokenizerUtils.split(relative, "/\\");
                if (segments.size() < 3) {
                    continue;
                }
                int n = segments.size();
                String artifactId = segments.get(n - 3);
                String version = segments.get(n - 2);
                String groupId = String.join(".", segments.subList(0, n - 3));
                id = NIdBuilder.of(groupId, artifactId).version(version).build();
            }
            addToShortNameIndex(index, id);
        }
        return index;
    }

    private void updateShortNameIndex(NId id, boolean add) {
        if (id == null) {
            return;
        }
        try {
            NWorkspaceLockUtils.withLock(
                    NWorkspaceLockUtils.workspaceLock("short-names-index", NWorkspaceLockUtils.SHORT_LEASE),
                    NWorkspaceLockUtils.SHORT_TIMEOUT,
                    () -> {
                        Map<String, Set<String>> index = readShortNameIndexOrNull();
                        if (index == null) {
                            index = buildShortNameIndex();
                        }
                        if (add) {
                            addToShortNameIndex(index, id);
                        } else {
                            removeFromShortNameIndex(index, id);
                        }
                        writeShortNameIndex(index);
                        return null;
                    }
            );
        } catch (Exception ex) {
            // the index is an optimization; never fail an install/uninstall on it
            _LOG().log(NMsg.ofC("unable to update short name index for %s : %s", id, ex).asFineFail(ex));
        }
    }

    private static void addToShortNameIndex(Map<String, Set<String>> index, NId id) {
        String key = shortNameKey(id);
        if (key.isEmpty()) {
            return;
        }
        index.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(id.longId().toString());
    }

    private static void removeFromShortNameIndex(Map<String, Set<String>> index, NId id) {
        String key = shortNameKey(id);
        if (key.isEmpty()) {
            return;
        }
        Set<String> ids = index.get(key);
        if (ids != null) {
            ids.remove(id.longId().toString());
            if (ids.isEmpty()) {
                index.remove(key);
            }
        }
    }

    private void writeShortNameIndex(Map<String, Set<String>> index) {
        NPath path = shortNameIndexPath();
        NPath temp = path.resolveSibling(path.name() + "." + UUID.randomUUID() + ".part");
        try {
            Map<String, List<String>> raw = new LinkedHashMap<>();
            for (Map.Entry<String, Set<String>> e : index.entrySet()) {
                if (!e.getValue().isEmpty()) {
                    raw.put(e.getKey(), new ArrayList<>(e.getValue()));
                }
            }
            path.mkParentDirs();
            CoreNConfigFiles.write(raw, temp);
            temp.moveTo(path, NPathOption.REPLACE_EXISTING);
        } finally {
            if (temp.isRegularFile()) {
                temp.delete();
            }
        }
    }

    private static String shortNameKey(String shortName) {
        return shortName == null ? "" : shortName.trim();
    }

    private static String shortNameKey(NId id) {
        return shortNameKey(id.builder().groupId("").build().shortName());
    }

    @Override
    public String loadInstalledDefaultVersion(NId id) {
        NPath pp = NPath.of(NStoreKey.ofConf(id.builder().version("ANY").build()))
                .resolveSibling("default-version");
        String defaultVersion = "";
        if (pp.isRegularFile()) {
            try {
                defaultVersion = new String(pp.readBytes()).trim();
            } catch (Exception ex) {
                defaultVersion = "";
            }
        }
        return defaultVersion;
    }

    @Override
    public void saveInstalledDefaultVersion(NId id) {
        String version = id.version().value();
        NPath pp = NPath.of(NStoreKey.ofConf(id.builder().version("ANY").build()))
                .resolveSibling("default-version");
        withConfigLock(pp, () -> {
            if (NBlankable.isBlank(version)) {
                if (pp.isRegularFile()) {
                    pp.delete();
                }
            } else {
                pp.mkParentDirs();
                pp.writeString(version.trim());
            }
        });
    }

    private static NLog _LOG() {
        return NLog.of(NWorkspaceStoreOnDisk.class);
    }

    @Override
    public void saveLocationKey(NStoreKey k, Object value) {
        NPath path = NPath.of(k);
        if (value == null) {
            path.delete();
        } else if (value instanceof String) {
            NAtomicFileWriter.writeString(path.toPath().get(), (String) value,
                    java.nio.charset.StandardCharsets.UTF_8);
        } else if (value instanceof NDescriptor) {
            try {
                NDescriptorWriter.of().ntf(false).print((NDescriptor) value, path);
            } catch (Exception ex) {
                _LOG()
                        .log(NMsg.ofC("failed to print %s", path).asFineFail(ex));
                //
            }
        } else {
            NElementWriter.ofJson().write(value, path);
        }
    }

    @Override
    public <T> T loadLocationKey(NStoreKey k, Class<T> type) {
        NPath path = NPath.of(k);
        invalidateIfObsolete(k, path);
        if (path.isRegularFile()) {
            if (String.class.equals(type)) {
                return (T) path.readString();
            } else if (NDescriptor.class.equals(type)) {
                return (T) NDescriptorParser.of().parse(path).orNull();
            } else {
                return NElementReader.ofJson().read(path, type);
            }
        }
        return null;
    }

    @Override
    public boolean deleteLocationKey(NStoreKey k) {
        NPath path = NPath.of(k);
        if (path.isRegularFile()) {
            path.delete();
            return true;
        }
        return false;
    }

    private static void invalidateIfObsolete(NStoreKey k, NPath cachePath) {
        try {
            if (k.type() == NStoreType.CACHE && cachePath.isRegularFile() && CoreIOUtils.isObsoletePath(cachePath)) {
                cachePath.delete();
            }
        } catch (Exception e) {
            //
        }
    }


}
