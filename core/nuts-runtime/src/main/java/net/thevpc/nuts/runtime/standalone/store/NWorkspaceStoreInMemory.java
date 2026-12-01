package net.thevpc.nuts.runtime.standalone.store;

import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.core.NStoreKey;
import net.thevpc.nuts.core.NRepository;
import net.thevpc.nuts.core.NRepositoryConfig;
import net.thevpc.nuts.runtime.standalone.repository.impl.main.InstallInfoConfig;
import net.thevpc.nuts.runtime.standalone.repository.index.NanoDBNIdSerializer;
import net.thevpc.nuts.runtime.standalone.workspace.config.*;
import net.thevpc.nuts.runtime.standalone.xtra.nanodb.NanoDB;
import net.thevpc.nuts.runtime.standalone.xtra.nanodb.mem.NanoDBInMemory;

import java.util.*;

public class NWorkspaceStoreInMemory extends AbstractNWorkspaceStore {
    private NWorkspaceConfigBoot storedConfigBoot;
    private NWorkspaceConfigSecurity storedConfigSecurity;
    private NWorkspaceConfigMain storedConfigMain;
    private NWorkspaceConfigApi storedConfigApi;
    private Map<NVersion, NWorkspaceConfigApi> storedConfigApiByVersion = new HashMap<>();
    private Map<NVersion, NWorkspaceConfigSecurity> storedConfigSecurityByVersion = new HashMap<>();
    private Map<NVersion, NWorkspaceConfigMain> storedConfigMainByVersion = new HashMap<>();
    private Map<String, NRepositoryConfig> repoConfigMap = new HashMap<>();
    private NWorkspaceConfigRuntime storedConfigRuntime;
    private NanoDB varDB;
    private NanoDB cacheDB;
    private HashMap<NStoreKey, Object> locationKeyToObjectConfMap = new HashMap<>();
    private Map<NId, Map<NId, InstallInfoConfig>> shortToLongToInstallInfoConfigMap = new HashMap<>();
    private Map<NId, String> shortToDefaultVersionMap = new HashMap<>();

    public NWorkspaceStoreInMemory() {
    }

    @Override
    public NanoDB cacheDB() {
        if (cacheDB == null) {
            cacheDB = new NanoDBInMemory();
            cacheDB.getSerializers().setSerializer(NId.class, () -> new NanoDBNIdSerializer());
        }
        return cacheDB;
    }

    @Override
    public NanoDB varDB() {
        if (varDB == null) {
            varDB = new NanoDBInMemory();
            varDB.getSerializers().setSerializer(NId.class, () -> new NanoDBNIdSerializer());
        }
        return varDB;
    }

    @Override
    public boolean isValidWorkspaceFolder() {
        return storedConfigBoot != null;
    }

    @Override
    public NWorkspaceConfigBoot loadWorkspaceConfigBoot() {
        return storedConfigBoot == null ? null : storedConfigBoot.copy();
    }


    @Override
    public void saveWorkspaceConfigBoot(NWorkspaceConfigBoot value) {
        this.storedConfigBoot = value == null ? null : value.copy();
    }

    @Override
    public void saveConfigSecurity(NWorkspaceConfigSecurity value) {
        this.storedConfigSecurity = value == null ? null : value.copy();
    }

    @Override
    public void saveConfigMain(NWorkspaceConfigMain value) {
        this.storedConfigMain = value == null ? null : value.copy();
    }

    @Override
    public void saveConfigApi(NWorkspaceConfigApi value) {
        this.storedConfigApi = value == null ? null : value.copy();
    }

    @Override
    public void saveConfigRuntime(NWorkspaceConfigRuntime value) {
        this.storedConfigRuntime = value == null ? null : value.copy();
    }

    public NWorkspaceConfigBoot loadWorkspaceConfigBoot(NPath workspacePath) {
        if (Objects.equals(workspacePath, NWorkspace.of().location())) {
            return storedConfigBoot;
        }
        return null;
    }

    @Override
    public NWorkspaceConfigApi loadConfigApi(NId apiId) {
        if (apiId == null) {
            apiId = NWorkspace.of().apiId();
        }
        if (apiId.equals(NWorkspace.of().apiId())) {
            return storedConfigApi;
        }
        return storedConfigApiByVersion.get(apiId.version());
    }

    @Override
    public NWorkspaceConfigRuntime loadConfigRuntime() {
        return storedConfigRuntime == null ? null : storedConfigRuntime.copy();
    }

    @Override
    public NWorkspaceConfigSecurity loadConfigSecurity(NId apiId) {
        if (apiId == null) {
            apiId = NWorkspace.of().apiId();
        }
        if (apiId.equals(NWorkspace.of().apiId())) {
            return storedConfigSecurity;
        }
        return storedConfigSecurityByVersion.get(apiId.version());
    }

    @Override
    public NWorkspaceConfigMain loadConfigMain(NId apiId) {
        if (apiId == null) {
            apiId = NWorkspace.of().apiId();
        }
        if (apiId.equals(NWorkspace.of().apiId())) {
            return storedConfigMain;
        }
        return storedConfigMainByVersion.get(apiId.version());
    }


    @Override
    public boolean saveRepoConfig(NRepository repository, NRepositoryConfig config) {
        NRepositoryConfig old = repoConfigMap.put(repository.config().storeLocation().toString(), config.copy());
        return old == null;
    }

    @Override
    public NRepositoryConfig loadRepoConfig(String location, String name) {
        NRepositoryConfig y = repoConfigMap.get(location);
        return y == null ? null : y.copy();
    }

    @Override
    public void saveInstallInfoConfig(InstallInfoConfig installInfoConfig) {
        Map<NId, InstallInfoConfig> longToInstallInfoConfigMap = shortToLongToInstallInfoConfigMap.computeIfAbsent(installInfoConfig.getId().shortId(), r -> new HashMap<>());
        longToInstallInfoConfigMap.put(installInfoConfig.getId().longId(), installInfoConfig);
    }

    @Override
    public InstallInfoConfig loadInstallInfoConfig(NId id) {
        Map<NId, InstallInfoConfig> longToInstallInfoConfigMap = shortToLongToInstallInfoConfigMap.get(id.shortId());
        if (longToInstallInfoConfigMap != null) {
            return longToInstallInfoConfigMap.get(id.longId());
        }
        return null;
    }

    @Override
    public void deleteInstallInfoConfig(NId id) {
        Map<NId, InstallInfoConfig> longToInstallInfoConfigMap = shortToLongToInstallInfoConfigMap.get(id.shortId());
        if (longToInstallInfoConfigMap != null) {
            longToInstallInfoConfigMap.remove(id.longId());
        }
    }

    @Override
    public Iterator<InstallInfoConfig> searchInstalledVersions() {
        return shortToLongToInstallInfoConfigMap.values().stream().flatMap(x -> x.values().stream()).iterator();
    }

    @Override
    public Iterator<NVersion> searchInstalledVersions(NId id) {
        Map<NId, InstallInfoConfig> nIdInstallInfoConfigMap = shortToLongToInstallInfoConfigMap.get(id.shortId());
        if (nIdInstallInfoConfigMap != null) {
            return nIdInstallInfoConfigMap.values().stream().map(x -> x.getId().version()).iterator();
        }
        return Collections.emptyIterator();
    }

    @Override
    public Iterator<NId> searchInstalledIdsByShortName(String shortName) {
        String key = shortNameKey(shortName);
        List<NId> result = new ArrayList<>();
        for (Map<NId, InstallInfoConfig> versions : shortToLongToInstallInfoConfigMap.values()) {
            for (InstallInfoConfig c : versions.values()) {
                if (c != null && c.getId() != null && key.equals(shortNameKey(c.getId()))) {
                    result.add(c.getId());
                }
            }
        }
        return result.iterator();
    }

    private static String shortNameKey(String shortName) {
        return shortName == null ? "" : shortName.trim();
    }

    private static String shortNameKey(NId id) {
        return shortNameKey(id.builder().groupId("").build().shortName());
    }

    @Override
    public String loadInstalledDefaultVersion(NId id) {
        return shortToDefaultVersionMap.get(id.shortId());
    }

    @Override
    public void saveInstalledDefaultVersion(NId id) {
        shortToDefaultVersionMap.put(id.shortId(), id.version().value());
    }


    @Override
    public void saveLocationKey(NStoreKey k, Object value) {
        locationKeyToObjectConfMap.put(k, value);

    }

    @Override
    public <T> T loadLocationKey(NStoreKey k, Class<T> type) {
        Object obj = locationKeyToObjectConfMap.get(k);
        if (obj == null) {
            return null;
        }
        return (T) obj;
    }

    @Override
    public boolean deleteLocationKey(NStoreKey k) {
        return locationKeyToObjectConfMap.remove(k) != null;
    }
}
