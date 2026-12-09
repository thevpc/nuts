/**
 * ====================================================================
 * Nuts : Network Updatable Things Service
 * (universal package manager)
 * <br>
 * is a new Open Source Package Manager to help install packages and libraries
 * for runtime execution. Nuts is the ultimate companion for maven (and other
 * build managers) as it helps installing all package dependencies at runtime.
 * Nuts is not tied to java and is a good choice to share shell scripts and
 * other 'things' . It's based on an extensible architecture to help supporting a
 * large range of sub managers / repositories.
 * <br>
 * <p>
 * Copyright [2020] [thevpc]
 * Licensed under the GNU LESSER GENERAL PUBLIC LICENSE Version 3 (the "License");
 * you may  not use this file except in compliance with the License. You may obtain
 * a copy of the License at https://www.gnu.org/licenses/lgpl-3.0.en.html
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 * either express or implied. See the License for the specific language
 * governing permissions and limitations under the License.
 * <br> ====================================================================
 */
package net.thevpc.nuts.runtime.standalone.repository.impl.main;

import net.thevpc.nuts.core.*;

import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.command.*;
import net.thevpc.nuts.internal.rpi.NDefinitionFilterRPI;
import net.thevpc.nuts.pipeline.NIterator;
import net.thevpc.nuts.pipeline.NIteratorBuilder;
import net.thevpc.nuts.pipeline.NStream;
import net.thevpc.nuts.platform.NStoreType;
import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.runtime.standalone.definition.NDefinitionFilterUtils;
import net.thevpc.nuts.runtime.standalone.definition.NDefinitionHelper;
import net.thevpc.nuts.runtime.standalone.definition.filter.NPatternDefinitionFilter;
import net.thevpc.nuts.runtime.standalone.definition.filter.SafeNDefinitionFilter;
import net.thevpc.nuts.runtime.standalone.extension.NIdClassLoaderRegistry;
import net.thevpc.nuts.runtime.standalone.store.NWorkspaceStore;
import net.thevpc.nuts.runtime.standalone.concurrent.NWorkspaceLockUtils;
import net.thevpc.nuts.runtime.standalone.collections.NLRUMapImpl;
import net.thevpc.nuts.security.NSecurityManager;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.io.NIOException;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.collections.NCollections;
import net.thevpc.nuts.log.NLog;

import net.thevpc.nuts.runtime.standalone.definition.DefaultNInstallInfo;
import net.thevpc.nuts.runtime.standalone.repository.cmd.deploy.AbstractNDeployRepositoryCmd;
import net.thevpc.nuts.runtime.standalone.repository.cmd.fetch.AbstractNFetchContentRepositoryCmd;
import net.thevpc.nuts.runtime.standalone.repository.cmd.fetch.AbstractNFetchDescriptorRepositoryCmd;
import net.thevpc.nuts.runtime.standalone.repository.cmd.push.AbstractNPushRepositoryCmd;
import net.thevpc.nuts.runtime.standalone.repository.cmd.search.AbstractNSearchRepositoryCmd;
import net.thevpc.nuts.runtime.standalone.repository.cmd.search.AbstractNSearchVersionsRepositoryCmd;
import net.thevpc.nuts.runtime.standalone.repository.cmd.undeploy.AbstractNUndeployRepositoryCmd;
import net.thevpc.nuts.runtime.standalone.repository.cmd.updatestats.AbstractNUpdateRepositoryStatsCmd;
import net.thevpc.nuts.runtime.standalone.repository.impl.AbstractNRepository;
import net.thevpc.nuts.runtime.standalone.repository.impl.NRepositoryExt0;
import net.thevpc.nuts.runtime.standalone.repository.impl.NRepositoryFolderHelper;
import net.thevpc.nuts.runtime.standalone.workspace.DefaultNWorkspace;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceUtils;
import net.thevpc.nuts.runtime.standalone.xtra.expr.StringTokenizerUtils;
import net.thevpc.nuts.spi.*;
import net.thevpc.nuts.util.*;

import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Callable;

/**
 * @author thevpc
 */
public class DefaultNInstalledRepository extends AbstractNRepository implements NInstalledRepository, NRepositoryExt0 {

    public static final String INSTALLED_REPO_UUID = "<main>";
    public static final String NUTS_INSTALL_FILE = "nuts-install.tson";
    private final NRepositoryFolderHelper deployments;
    private final Map<NId, String> cachedDefaultVersions = new NLRUMapImpl<>(200);

    public DefaultNInstalledRepository(NBootOptions bOptions) {
        super();
        this.deployments = new NRepositoryFolderHelper(this,
                NPath.of(bOptions.getStoreType(NStoreType.LIB).get()).resolve(NConstants.Folders.ID)
                , false,
                "lib", NElement.ofObjectBuilder().set("repoKind", "lib").build()
        );
        configModel = new InstalledRepositoryConfigModel(workspace, this);
    }

    protected NLog _LOG() {
        return NLog.of(DefaultNInstalledRepository.class);
    }


    @Override
    public boolean isDefaultVersion(NId id) {
        String v = getDefaultVersion(id);
        return v.equals(id.version().toString());
    }

    @Override
    public String bootConnectionString() {
        return null;
    }

    @Override
    public boolean isTemporary() {
        return false;
    }

    @Override
    public NIterator<NInstallInformation> searchInstallInformation() {
        return NStream.ofIterator(_wstore().searchInstalledVersions())
                .map(x -> {
                    try {
                        if (x != null) {
                            return getInstallInformation(x);
                        }
                    } catch (Exception ex) {
                        _LOG().log(NMsg.ofJ("unable to parse {0}", x).asError(ex));
                    }
                    return null;
                })
                .filter(NPredicate.ofNonNull())
                .iterator();
    }

    @Override
    public NIterator<NId> searchInstalledIdsByShortName(String shortName) {
        return NIterator.of(_wstore().searchInstalledIdsByShortName(shortName));
    }

    @Override
    public String getDefaultVersion(NId id) {
        NId baseVersion = id.shortId();
        synchronized (cachedDefaultVersions) {
            String p = cachedDefaultVersions.get(baseVersion);
            if (p != null) {
                return p;
            }
        }
        String defaultVersion = NStringUtils.strip(_wstore().loadInstalledDefaultVersion(id));
        synchronized (cachedDefaultVersions) {
            cachedDefaultVersions.put(baseVersion, defaultVersion);
        }
        return defaultVersion;
    }

    @Override
    public void setDefaultVersion(NId id) {
        NId baseVersion = id.shortId();
        _wstore().saveInstalledDefaultVersion(id);
        String version = id.version().value();
        synchronized (cachedDefaultVersions) {
            cachedDefaultVersions.put(baseVersion, version);
        }
        invalidateInstallationDigest();
    }

    @Override
    public NInstallInformation getInstallInformation(NId id) {
        InstallInfoConfig c = _wstore().loadInstallInfoConfig(id);
        return c != null ? getInstallInformation(c) : DefaultNInstallInfo.notInstalled(id);
    }

    @Override
    public NInstallStatus getInstallStatus(NId id) {
        NInstallInformation ii = getInstallInformation(id);
        if (ii == null) {
            return NInstallStatus.NONE;
        }
        return ii.installStatus();
    }

    @Override
    public void install(NId id, NId forId) {
        withInstallInfoLock(id, () -> {
            installImpl(id, forId);
            return null;
        });
    }

    private void installImpl(NId id, NId forId) {
        boolean succeeded = false;
        NWorkspaceUtils.of().checkReadOnly();
        InstallInfoConfig ii = _wstore().loadInstallInfoConfig(id);
        try {
            String repository = id.repository();
            NRepository r = workspace.getRepository(repository).orNull();
            if (ii == null) {
                ii = new InstallInfoConfig();
                ii.setId(id);
                ii.setInstalled(forId == null);
                if (r != null) {
                    ii.setSourceRepoName(r.name());
                    ii.setSourceRepoUUID(r.uuid());
                }
                saveCreate(ii);
            } else {
                InstallInfoConfig ii0 = ii.copy();
                ii.setId(id);
                ii.setInstalled(forId == null);
                if (r != null) {
                    ii.setSourceRepoName(r.name());
                    ii.setSourceRepoUUID(r.uuid());
                }
                saveUpdate(ii, ii0);
            }

            invalidateInstallationDigest();
            succeeded = true;
        } catch (UncheckedIOException | NIOException ex) {
            throw new NNotInstallableException(id,
                    NMsg.ofC("failed to install %s : %s", id, ex)
                    , ex);
        } finally {
            addLog(NInstallLogAction.INSTALL, id, forId, null, succeeded);
        }
    }

    @Override
    public NInstallInformation install(NDefinition def) {
        boolean succeeded = false;
        try {
            NInstallInformation a = updateInstallInformation(def.id(), def, null, true, null);
            succeeded = true;
            return a;
        } finally {
            addLog(NInstallLogAction.INSTALL, def.id(), null, null, succeeded);
        }
    }

    @Override
    public void uninstall(NDefinition def) {
        withInstallInfoLock(def.id(), () -> {
            uninstallImpl(def);
            return null;
        });
    }

    private void uninstallImpl(NDefinition def) {
        boolean succeeded = false;
        NWorkspaceUtils.of().checkReadOnly();
        NId id = def.id();
        NInstallStatus installStatus = getInstallStatus(id);
        if (!installStatus.isInstalled()) {
            throw new NNotInstalledException(id);
        }
        try {
            String pck = def.descriptor().packaging();
            undeploy().id(id.builder().packaging(NBlankable.isBlank(pck) ? "jar" : pck).build())
                    //.setFetchMode(NutsFetchMode.LOCAL)
                    .run();
            _wstore().deleteInstallInfoConfig(id);
            String v = getDefaultVersion(id);
            if (v != null && v.equals(id.version().value())) {
                Iterator<NId> versions = searchVersions().id(id).filter(NDefinitionFilter.ofInstalled(true)) //search only in installed, ignore deployed!
                        .fetchMode(NFetchMode.LOCAL)
                        .getResult();
                List<NId> nutsIds = NCollections.list(versions == null ? Collections.emptyIterator() : versions);
                nutsIds.sort(null);
                if (!nutsIds.isEmpty()) {
                    setDefaultVersion(nutsIds.get(0));
                } else {
                    setDefaultVersion(id.builder().version("").build());
                }
            }
            succeeded = true;
        } catch (Exception ex) {
            throw new NNotInstalledException(id);
        } finally {
            addLog(NInstallLogAction.UNINSTALL, id, null, null, succeeded);
        }
    }

    @Override
    public NInstallInformation require(NDefinition def, NId[] forIds, NDependencyScope scope) {
        List<NId> ids = new ArrayList<>();
        if (def != null && def.id() != null) {
            ids.add(def.id());
        }
        if (forIds != null) {
            ids.addAll(Arrays.asList(forIds));
        }
        return withInstallInfoLocks(ids, () -> requireImpl(def, forIds, scope));
    }

    private NInstallInformation requireImpl(NDefinition def, NId[] forIds, NDependencyScope scope) {
        boolean succeeded = false;
        NId requiredId = def.id();
        NInstallInformation nInstallInformation = updateInstallInformation(def.id(), def, null, null, true);
        if (forIds != null) {
            for (NId requestorId : forIds) {
                if (requestorId != null) {
                    succeeded = false;
                    try {
                        if (scope == null) {
                            scope = NDependencyScope.API;
                        }
                        //remove repository requiredId id!
                        requiredId = requiredId.builder().repository(null).build();


                        InstallInfoConfig fi = _wstore().loadInstallInfoConfig(requiredId);
                        if (fi == null) {
                            throw new NInstallException(requiredId);
                        }
                        InstallInfoConfig fi0 = fi.copy();
                        InstallInfoConfig ti = _wstore().loadInstallInfoConfig(requestorId);
                        InstallInfoConfig ti0 = ti == null ? null : ti.copy();
                        fi.setRequiredBy(addDistinct(fi.getRequiredBy(), new InstallDepConfig(requestorId, scope)));
                        saveUpdate(fi, fi0);
                        if (ti == null) {
                            ti = new InstallInfoConfig();
                            ti.setId(requestorId);
                            ti.setRequires(addDistinct(ti.getRequires(), new InstallDepConfig(requiredId, scope)));
                            saveCreate(ti);
                        } else {
                            ti.setRequires(addDistinct(ti.getRequires(), new InstallDepConfig(requiredId, scope)));
                            saveUpdate(ti, ti0);
                        }
                        succeeded = true;
                    } finally {
                        addLog(NInstallLogAction.REQUIRE, requiredId, requestorId, null, succeeded);
                    }
                }
            }
        }
        return nInstallInformation;
    }

    @Override
    public void unrequire(NId requiredId, NId requestorId, NDependencyScope scope) {
        withInstallInfoLocks(Arrays.asList(requiredId, requestorId), () -> {
            unrequireImpl(requiredId, requestorId, scope);
            return null;
        });
    }

    private void unrequireImpl(NId requiredId, NId requestorId, NDependencyScope scope) {
        Instant now = Instant.now();
        String user = NSecurityManager.of().currentUsername();
        boolean succeeded = false;
        try {
            if (scope == null) {
                scope = NDependencyScope.API;
            }
            InstallInfoConfig fi = _wstore().loadInstallInfoConfig(requiredId);
            if (fi == null) {
                throw new NInstallException(requiredId);
            }
            InstallInfoConfig ti = _wstore().loadInstallInfoConfig(requestorId);
            if (ti == null) {
                throw new NInstallException(requestorId);
            }
            InstallInfoConfig fi0 = fi.copy();
            InstallInfoConfig ti0 = ti.copy();

            fi.setRequiredBy(removeDistinct(fi.getRequiredBy(), new InstallDepConfig(requestorId, scope)));
            ti.setRequires(removeDistinct(ti.getRequires(), new InstallDepConfig(requiredId, scope)));
            if (fi.isRequired() != fi.getRequiredBy().size() > 0) {
                fi.setRequired(fi.getRequiredBy().size() > 0);
            }
            saveUpdate(fi, fi0);
            saveUpdate(ti, ti0);
            succeeded = true;
        } finally {
            addLog(NInstallLogAction.UNREQUIRE, requiredId, requestorId, null, succeeded);
        }
    }

    @Override
    public NStream<NInstallLogRecord> findLog() {
        return InstallLogItemTable.of(workspace).stream();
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

    private <A> List<A> addDistinct(List<A> old, A v) {
        LinkedHashSet<A> s = new LinkedHashSet<>();
        if (old != null) {
            s.addAll(old);
        }
        if (v != null) {
            s.add(v);
        }
        return new ArrayList<>(s);
    }

    private <A> List<A> removeDistinct(List<A> old, A v) {
        LinkedHashSet<A> s = new LinkedHashSet<>();
        if (old != null) {
            s.addAll(old);
        }
        if (v != null) {
            s.remove(v);
        }
        return new ArrayList<>(s);
    }


    public NIterator<InstallInfoConfig> searchInstallConfig() {
        return NIterator.of(_wstore().searchInstalledVersions());
    }

    private NWorkspaceStore _wstore() {
        return ((NWorkspaceExt) workspace).store();
    }

    public NInstallInformation getInstallInformation(InstallInfoConfig ii) {
        NSession session = workspace.currentSession();
        boolean obsolete = false;
        boolean defaultVersion = false;
        if (ii.isInstalled()) {
            defaultVersion = isDefaultVersion(ii.getId());
        }
        Instant expireTime = session.expireTime().orNull();
        if (expireTime != null && (ii.isInstalled() || ii.isRequired() || ii.isDeployed())) {
            Instant lastModifiedDate = ii.getLastModificationDate();
            if (lastModifiedDate == null) {
                lastModifiedDate = ii.getCreationDate();
            }
            if (lastModifiedDate == null || lastModifiedDate.isBefore(expireTime)) {
                obsolete = true;
            }
        }
        NInstallStatus s = NInstallStatus.of(ii.isDeployed(), ii.isInstalled(), ii.isRequired(), obsolete, defaultVersion);
        return new DefaultNInstallInfo(ii.getId(),
                s,
                NPath.of(NStoreKey.ofBin(ii.getId())),
                ii.getCreationDate(),
                ii.getLastModificationDate(),
                ii.getCreationUser(),
                ii.getSourceRepoName(),
                ii.getSourceRepoUUID(),
                false, false //will be processed later!
        );
    }

    @Override
    public NInstallInformation deploy(NDefinition def) {
        this.deploy()
                .id(def.id())
                .content(def.content().orNull())
                //.setFetchMode(NutsFetchMode.LOCAL)
                .descriptor(def.descriptor())
                .run();
        return getInstallInformation(def.id());
    }

    private NInstallInformation updateInstallInformation(NId id1, NDefinition def, Boolean deployed, Boolean install, Boolean require) {
        return withInstallInfoLock(id1, () -> {
            NInstallInformation result = updateInstallInformationImpl(id1, def, deployed, install, require);
            invalidateInstallationDigest();
            return result;
        });
    }

    private NInstallInformation updateInstallInformationImpl(NId id1, NDefinition def, Boolean deployed, Boolean install, Boolean require) {
        InstallInfoConfig ii = _wstore().loadInstallInfoConfig(id1);
        boolean wasInstalled = false;
        boolean wasRequired = false;
        boolean wasDeployed = false;
        if (ii == null) {
//            for (NutsDependency dependency : def.getDependencies()) {
//                Iterator<NutsId> it = searchVersions().setId(dependency.getId()).setSession(NutsWorkspaceHelper.createRepositorySession(session, this, NutsFetchMode.DEPLOYED)).getResult();
//                if (!it.hasNext()) {
//                    throw new IllegalArgumentException("failed to install " + def.getId() + " as dependencies are missing.");
//                }
//            }
            NId id = id1;
            NWorkspaceUtils.of().checkReadOnly();
            try {
                boolean _deploy;
                boolean _install;
                boolean _require;
                if (install == null && require == null && deployed == null) {
                    _deploy = false;
                    _install = false;
                    _require = false;
                } else if (install != null) {
                    _deploy = deployed == null || deployed;
                    _install = install;
                    _require = require != null && require;
                } else if (require != null) {
                    _deploy = deployed == null || require;
                    _install = install != null && install;
                    _require = require;
                } else if (deployed != null) {
                    _deploy = deployed;
                    _install = install != null && install;
                    _require = require != null && require;
                } else {
                    _deploy = deployed != null && deployed;
                    _install = install != null && install;
                    _require = require != null && require;
                }

                ii = new InstallInfoConfig();
                ii.configVersion(DefaultNWorkspace.VERSION_INSTALL_INFO_CONFIG);
                ii.setId(id);
                ii.setDeployed(_deploy);
                ii.setInstalled(_install);
                ii.setRequired(_require);
                saveCreate(ii);
            } catch (UncheckedIOException | NIOException ex) {
                throw new NNotInstallableException(id, NMsg.ofC("failed to install %s : %s", id, ex), ex);
            }
            DefaultNInstallInfo uu = (DefaultNInstallInfo) getInstallInformation(ii);
            uu.setWasInstalled(false);
            uu.setWasRequired(false);
            uu.setJustInstalled(install != null && install);
            uu.setJustRequired(require != null && require);
            return uu;
        } else {
            InstallInfoConfig ii0 = ii.copy();
            wasDeployed = ii.isDeployed();
            wasInstalled = ii.isInstalled();
            wasRequired = ii.isRequired();
            boolean _deploy = wasDeployed;
            boolean _install = wasInstalled;
            boolean _require = wasRequired;
            if (deployed != null) {
                _deploy = deployed;
            }
            if (install != null) {
                _install = install;
            }
            if (require != null) {
                _require = require;
            }
            ii.setDeployed(_deploy);
            ii.setInstalled(_install);
            ii.setRequired(_require);
            saveUpdate(ii, ii0);
            DefaultNInstallInfo uu = (DefaultNInstallInfo) getInstallInformation(ii);
            uu.setWasInstalled(wasInstalled);
            uu.setWasRequired(wasRequired);
            uu.setJustInstalled(install != null && install);
            uu.setJustRequired(require != null && require);
            return uu;
        }
    }

    private void saveCreate(InstallInfoConfig ii) {
        Instant now = Instant.now();
        String user = NSecurityManager.of().currentUsername();
        if (ii.getCreationUser() == null) {
            ii.setCreationUser(user);
        }
        if (ii.getCreationDate() == null) {
            ii.setCreationDate(now);
        }
        ii.configVersion(DefaultNWorkspace.VERSION_INSTALL_INFO_CONFIG);
        _wstore().saveInstallInfoConfig(ii);
    }

    private void saveUpdate(InstallInfoConfig ii, InstallInfoConfig ii0) {
        Instant now = Instant.now();
        String user = NSecurityManager.of().currentUsername();
        if (ii.getCreationUser() == null) {
            ii.setCreationUser(user);
        }
        if (ii.getCreationDate() == null) {
            ii.setCreationDate(now);
        }
        if (!ii.equals(ii0)) {
            ii.setLastModificationDate(now);
            ii.setLastModificationUser(user);
            ii.configVersion(DefaultNWorkspace.VERSION_INSTALL_INFO_CONFIG);
            _wstore().saveInstallInfoConfig(ii);
        }
    }

    public void addString(NId id, String name, String value) {
        getPath(id, name).writeString(value);
    }

    public <T> T readJson(NId id, String name, Class<T> clazz) {
        return net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.read(getPath(id, name), clazz);
    }

    public void printJson(NId id, String name, InstallInfoConfig value) {
        value.configVersion(workspace.apiVersion());
        net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.write(value, getPath(id, name));
    }

    public void remove(NId id, String name) {
        net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles.delete(getPath(id, name));
    }

    public boolean contains(NId id, String name) {
        return getPath(id, name).isRegularFile();
    }

    public NPath getPath(NId id, String name) {
        return NPath.of(NStoreKey.ofConf(id)).resolve(name);
    }

    /**
     * A leaf classloader is pinned for the lifetime of the classes it has already
     * defined. When Nuts runs an application embedded in its own JVM (for
     * instance {@code nuts exec --embedded}), a reinstall/expire may deploy the
     * very artifacts the running application is still using. Invalidating their
     * leaves in that case removes them from the cross-leaf lookup registry even
     * though the classes remain loaded, and later lazy resolutions (typically on
     * the AWT event thread) fail with {@link NoClassDefFoundError}.
     * <p>
     * In embedded mode the current JVM cannot replace already loaded classes
     * anyway, so keep the existing leaves registered and only refresh the
     * installed content for future processes.
     */
    private void invalidateLeafAfterContentChange(NId id) {
        NExecutionType processExecutionType = NWorkspace.of().bootOptions().executionType()
                .orElseGet(() -> NSession.of().executionType().orElse(NExecutionType.SPAWN));
        if (processExecutionType != NExecutionType.EMBEDDED) {
            NIdClassLoaderRegistry.invalidate(id);
        }
    }

    /////////////////////////////////////////////////////////////////////////////////////////////
    // implementation of repository

    /// //////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public NDeployRepositoryCmd deploy() {
        return new AbstractNDeployRepositoryCmd(this) {
            @Override
            public NDeployRepositoryCmd run() {
                boolean succeeded = false;
                try {
                    NDescriptor rep = deployments.deploy(this, NConfirmationMode.YES);
                    this.descriptor(rep);
                    this.id(rep.id());
                    invalidateLeafAfterContentChange(id());
                    updateInstallInformation(id(), null, true, null, null);
                    succeeded = true;
                } finally {
                    addLog(NInstallLogAction.DEPLOY, id(), null, null, succeeded);
                }
                return this;
            }
        };
    }

    @Override
    public NUndeployRepositoryCmd undeploy() {
        return new AbstractNUndeployRepositoryCmd(this) {
            @Override
            public NUndeployRepositoryCmd run() {
                boolean succeeded = false;
                try {
                    deployments.undeploy(this);
                    invalidateLeafAfterContentChange(id());
                    updateInstallInformation(id(), null, false, null, null);
                    succeeded = true;
                } finally {
                    addLog(NInstallLogAction.UNDEPLOY, id(), null, null, succeeded);
                }
                return this;
            }
        };
    }

    private static void invalidateInstallationDigest() {
        String uuid = UUID.randomUUID().toString();
        NWorkspaceExt.of().setInstallationDigest(uuid);
    }

    @Override
    public NPushRepositoryCmd push() {
        return new AbstractNPushRepositoryCmd(this) {
            @Override
            public NPushRepositoryCmd run() {
                throw new NIllegalArgumentException(
                        NMsg.ofC("unsupported push() for %s repository", name())
                );
            }
        };
    }

    @Override
    public NFetchDescriptorRepositoryCmd fetchDescriptor() {
        return new AbstractNFetchDescriptorRepositoryCmd(this) {
            @Override
            public NFetchDescriptorRepositoryCmd run() {
                result = deployments.fetchDescriptorImpl(id());
                return this;
            }
        };
    }

    @Override
    public NFetchContentRepositoryCmd fetchContent() {
        return new AbstractNFetchContentRepositoryCmd(this) {
            @Override
            public NFetchContentRepositoryCmd run() {
                result = deployments.fetchContentImpl(id());
                return this;
            }
        };
    }

    @Override
    public NSearchRepositoryCmd search() {
        return new AbstractNSearchRepositoryCmd(this) {
            @Override
            public NSearchRepositoryCmd run() {
                NDefinitionFilter ff = filter();
                NIterator<NId> idIter = null;
                // A bare command/artifact name (no group, no version) is the
                // common case for command resolution. Use the short-name index
                // instead of walking and parsing every nuts-install.json.
                NPatternDefinitionFilter[] patterns = NDefinitionFilterUtils.asPatternDefinitionFilterOrList(ff);
                if (patterns.length == 1) {
                    NId patternId = patterns[0].getId();
                    if (patternId != null
                            && patternId.groupId() == null
                            && patternId.version().isBlank()
                            && !NBlankable.isBlank(patternId.artifactId())
                            && !patternId.artifactId().contains("*")) {
                        idIter = searchInstalledIdsByShortName(
                                patternId.builder().groupId("").build().shortName());
                    }
                }
                if (idIter == null) {
                    NIterator<InstallInfoConfig> installIter = searchInstallConfig();
                    idIter = NIteratorBuilder.of(installIter)
                            .map(NFunction.of(InstallInfoConfig::getId).withDescription(NDescribables.ofDesc("NutsInstallInformation->Id")))
                            .build();
                }
                if (ff != null) {
                    idIter = NIteratorBuilder.of(idIter).filter(NDefinitionFilterUtils.toIdPredicate(ff)).build();
                }
                result = idIter; //deployments.searchImpl(getFilter(), session)
                if (result == null) {
                    result = NIterator.ofEmpty();
                }
                return this;
            }

        };
    }

    @Override
    public NSearchVersionsRepositoryCmd searchVersions() {
        return new AbstractNSearchVersionsRepositoryCmd(this) {
            @Override
            public NSearchVersionsRepositoryCmd run() {
                final NVersionFilter filter0 = id().version().toFilter();
                SafeNDefinitionFilter safeFilter = new SafeNDefinitionFilter(filter, NMsg.ofC("<installed>"));
                result = NStream.ofIterator(_wstore().searchInstalledVersions(id()))
                        .map(NFunction.of(vv -> {
                            NId newId = id().builder().version(vv).build();
                            if (filter0.acceptVersion(vv) && (safeFilter.acceptDefinition(NDefinitionHelper.ofIdOnlyFromRepo(newId, repo, "DefaultNInstalledRepository")))) {
                                return newId;
                            }
                            return null;
                        }, NElement.ofNamedTuple("filter",
                                NDescribables.describeResolveOrSimplify(filter0)
                        ))).nonNull().iterator();
                return this;
            }
        };
    }

    @Override
    public NUpdateRepositoryStatsCmd updateStatistics() {
        return new AbstractNUpdateRepositoryStatsCmd(this) {
            @Override
            public NUpdateRepositoryStatsCmd run() {
                deployments.reindexFolder();
                invalidateInstallationDigest();
                return this;
            }
        };
    }

    @Override
    public boolean isAcceptFetchMode(NFetchMode mode) {
        return mode == NFetchMode.LOCAL;
    }

    @Override
    public boolean isRemote() {
        return false;
    }

    public void addLog(NInstallLogAction action, NId id, NId requestor, String message, boolean succeeded) {
        InstallLogItemTable.of(workspace)
                .add(new NInstallLogRecord(
                        Instant.now(),
                        NSecurityManager.of().currentUsername(),
                        action,
                        id, requestor, message, succeeded
                ));
    }

    private <T> T withInstallInfoLock(NId id, Callable<T> callable) {
        return NWorkspaceLockUtils.withLock(
                NWorkspaceLockUtils.idLock(id, NUTS_INSTALL_FILE, NWorkspaceLockUtils.SHORT_LEASE),
                NWorkspaceLockUtils.SHORT_TIMEOUT,
                callable
        );
    }

    private <T> T withInstallInfoLocks(Collection<NId> ids, Callable<T> callable) {
        return NWorkspaceLockUtils.withLocks(
                NWorkspaceLockUtils.idLocks(ids, NUTS_INSTALL_FILE, NWorkspaceLockUtils.SHORT_LEASE),
                NWorkspaceLockUtils.SHORT_TIMEOUT,
                callable
        );
    }

}
