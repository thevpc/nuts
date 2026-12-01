package net.thevpc.nuts.runtime.standalone.workspace.cmd.install;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.command.*;
import net.thevpc.nuts.core.*;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.io.*;
import net.thevpc.nuts.log.NLog;
import net.thevpc.nuts.log.NMsgIntent;
import net.thevpc.nuts.platform.NStoreType;
import net.thevpc.nuts.platform.NRuntimeDistribution;
import net.thevpc.nuts.runtime.standalone.util.jclass.JavaJarUtils;
import net.thevpc.nuts.runtime.standalone.util.jclass.NJavaSdkUtils;
import net.thevpc.nuts.runtime.standalone.definition.DefaultNInstallInfo;
import net.thevpc.nuts.runtime.standalone.event.DefaultNInstallEvent;
import net.thevpc.nuts.runtime.standalone.event.DefaultNUpdateEvent;
import net.thevpc.nuts.runtime.standalone.executor.exec.NExecHelper;
import net.thevpc.nuts.runtime.standalone.extension.NExtensionListHelper;
import net.thevpc.nuts.runtime.standalone.id.util.CoreNIdUtils;
import net.thevpc.nuts.runtime.standalone.io.util.CoreIOUtils;
import net.thevpc.nuts.runtime.standalone.repository.impl.main.NInstalledRepository;
import net.thevpc.nuts.runtime.standalone.workspace.DefaultNWorkspace;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceUtils;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.DefaultNExecutionContextBuilder;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.NExecutionContextBuilder;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.recom.NRecommendationPhase;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.recom.RequestQueryInfo;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.recom.SafeRecommendationConnector;
import net.thevpc.nuts.runtime.standalone.workspace.config.ConfigEventType;
import net.thevpc.nuts.spi.NInstallerComponent;
import net.thevpc.nuts.spi.NRepositorySPI;
import net.thevpc.nuts.text.*;
import net.thevpc.nuts.util.*;

import java.util.*;
import java.util.stream.Collectors;

public class InstallHelper {
    private final DefaultNWorkspace ws;
    private final InstallCache cache;
    protected NDefinition[] result;
    protected NId[] failed;
    protected RuntimeException[] failedReasons;
    protected List<String> args;
    protected List<AbstractNInstall.ConditionalArguments> conditionalArguments;
    List<NDefinition> resultList = new ArrayList<>();
    List<NId> failedIdList = new ArrayList<>();
    List<RuntimeException> failedErrorList = new ArrayList<>();
    protected final InstallIdList list;
    boolean updateMode;

    public InstallHelper(DefaultNWorkspace ws, InstallIdList list, boolean updateMode, List<String> args, List<AbstractNInstall.ConditionalArguments> conditionalArguments) {
        this.ws = ws;
        this.cache = new InstallCache();
        this.list = list;
        this.updateMode = updateMode;
        this.args = args == null ? new ArrayList<>() : new ArrayList<>(args);
        this.conditionalArguments = conditionalArguments == null ? new ArrayList<>() : new ArrayList<>(conditionalArguments);
    }

    public InstallIdList getList() {
        return list;
    }

    public InstallIdCacheItem getCache(NId id) {
        return cache.get(id);
    }

    private void ensureLoaded(InstallIdInfo info) {
        if (!info.loaded) {
            if (info.cacheItem == null) {
                info.cacheItem = cache.get(info.id);
            }
            if (info.flags.force || info.flags.repair) {
                info.cacheItem.revalidate(true);
            } else {
                info.cacheItem.getDefinition();
            }
            if (info.flags.install) {
                info.cacheItem.getEffectiveDescriptor();
                info.cacheItem.getDependencies();
            }
            info.loaded = true;
        }
    }

    private void _revisitRequirements(InstallIdList list) {
        for (InstallIdInfo info : list.infos()) {
            if (!info.ignored && info.doError == null) {
                ensureLoaded(info);
                if (info.flags.install) {
                    for (NDependency dependency : info.cacheItem.getDependencies()) {
                        InstallIdCacheItem c = cache.get(dependency.toId());
                        if (!dependency.isOptional() && c.optional) {
                            c.optional = false;
                        }
                        if (info.flags.deployOnly) {
                            ensureLoaded(list.addAsDeployed(c.id, info.flags));
                        } else {
                            InstallFlags dependencyFlags = info.flags;
                            if (canReuseDependency(c, dependencyFlags)) {
                                dependencyFlags = dependencyFlags.copy();
                                dependencyFlags.install = false;
                            }
                            ensureLoaded(list.addAsRequired(c.id, info.id, dependencyFlags));
                        }
                    }
                }
            }
        }

    }

    private boolean canReuseDependency(InstallIdCacheItem dependency, InstallFlags flags) {
        if (updateMode || flags.force || flags.repair) {
            return false;
        }
        NInstallStatus status = dependency.getOldInstallStatus();
        if (!status.isDeployed() || !status.isInstalledOrRequired() || status.isObsolete()) {
            return false;
        }
        NRepositorySPI installedRepository = NWorkspaceUtils.of().toRepositorySPI(ws.getInstalledRepository());
        NDescriptor descriptor = installedRepository.fetchDescriptor().id(dependency.id).getResult();
        return descriptor != null && (descriptor.isNoContent()
                || installedRepository.fetchContent()
                .id(CoreNIdUtils.createContentFaceId(dependency.id, descriptor)).getResult() != null);
    }

    public void installAll() {
        for (InstallIdInfo info : list.infos()) {
            if (info.cacheItem == null) {
                info.cacheItem = cache.get(info.id);
            }
            info.cacheItem.getOldInstallStatus();
            if (!info.cacheItem.getOldInstallStatus().isInstalled()) {
                if (info.flags.repair) {
                    info.doError = "cannot repair non installed package";
                } else if (info.flags.switchVersion) {
                    info.doError = "cannot repair non installed package";
                } else {
                    info.flags.install = true;
                    info.flags.update = updateMode;
                }
            } else if (info.cacheItem.getOldInstallStatus().isObsolete()) {
                info.flags.install = true;
            } else if (info.cacheItem.getOldInstallStatus().isInstalled()) {
                if (!info.flags.repair && !info.flags.force) {
                    info.ignored = true;
                } else {
                    info.flags.install = true;
                    info.flags.update = updateMode;
                }
            } else if (info.cacheItem.getOldInstallStatus().isRequired()) {
                if (info.flags.switchVersion) {
                    info.doError = "cannot switch version for non installed package";
                } else {
                    info.flags.install = true;
                    info.flags.update = updateMode;
                }
            } else {
                throw new NUnexpectedException(NMsg.ofC("unsupported status %s", info.cacheItem.getOldInstallStatus()));
            }
        }
        _revisitRequirements(list);
        Map<String, List<InstallIdInfo>> error = list.infos().stream().filter(x -> x.doError != null).collect(Collectors.groupingBy(installIdInfo -> installIdInfo.doError));
        if (error.size() > 0) {
            StringBuilder sb = new StringBuilder();
            NPrintStream out = NOut.out();
            for (Map.Entry<String, List<InstallIdInfo>> stringListEntry : error.entrySet()) {
                out.println("the following " + (stringListEntry.getValue().size() > 1 ? "artifacts are" : "artifact is") + " cannot be ```error installed``` (" + stringListEntry.getKey() + ") : "
                        + stringListEntry.getValue().stream().map(x -> x.id)
                        .map(x -> NIdWriter.of().omitImportedGroupId(true).format(x.longId()).toString())
                        .collect(Collectors.joining(", ")));
                sb.append("\n" + "the following ").append(stringListEntry.getValue().size() > 1 ? "artifacts are" : "artifact is").append(" cannot be installed (").append(stringListEntry.getKey()).append(") : ").append(stringListEntry.getValue().stream().map(x -> x.id)
                        .map(x -> NIdWriter.of().omitImportedGroupId(true).format(x.longId()).toString())
                        .collect(Collectors.joining(", ")));
            }
            throw new NInstallException(null, NMsg.ofNtf(sb.toString().trim()), null);
        }
        NMemoryPrintStream mout = NMemoryPrintStream.of(NTerminalMode.FORMATTED);
        List<NId> nonIgnored = list.ids(x -> !x.ignored);
        List<NId> list_new_installed = list.ids(x -> x.flags.install && !x.isAlreadyExists());
        List<NId> list_new_required = list.ids(x -> x.flags.require && !x.flags.install && !x.isAlreadyExists());
        List<NId> list_required_reused = list.ids(x -> !x.flags.install && x.flags.require && x.isAlreadyExists());
        List<NId> list_required_installed = list.ids(x -> x.flags.install && x.isAlreadyRequired() && !x.isAlreadyInstalled());
        List<NId> list_required_reinstalled = list.ids(x -> x.flags.install && x.isAlreadyInstalled());
        List<NId> list_installed_setdefault = list.ids(x -> x.flags.switchVersion && x.isAlreadyInstalled());
        List<NId> installed_ignored = list.ids(x -> x.ignored);

        NSession session = NSession.of();
        if (!nonIgnored.isEmpty()) {
            if (session.isPlainTrace() || (!list.emptyCommand && session.confirm().orDefault() == NConfirmationMode.ASK)) {
                printList(mout, "new", "installed", list_new_installed);
                printList(mout, "new", "required", list_new_required);
                printList(mout, "required", "reused", list_required_reused);
                printList(mout, "required", "installed", list_required_installed);
                printList(mout, "required", "re-reinstalled", list_required_reinstalled);
                printList(mout, "installed", "set as default", list_installed_setdefault);
                printList(mout, "installed", "ignored", installed_ignored);
            }
            if (!list_required_reinstalled.isEmpty()) {
                mout.println("should we proceed re-installation?");
            } else {
                mout.println("should we proceed installation?");
            }
            if (!NIO.of().defaultTerminal().ask()
                    .forBoolean(NMsg.ofNtf(mout.toString()))
                    .defaultValue(true)
                    .cancelMessage(
                            NMsg.ofC("installation cancelled : %s ", nonIgnored.stream().map(NId::fullName).collect(Collectors.joining(", ")))
                    )
                    .booleanValue()) {
                throw new NCancelException(NMsg.ofC("installation cancelled: %s", nonIgnored.stream().map(NId::fullName).collect(Collectors.joining(", "))));
            }
        } else if (!installed_ignored.isEmpty()) {
            //all packages are already installed, ask if we need to re-install!
            if (session.isPlainTrace() || (!list.emptyCommand && session.confirm().orDefault() == NConfirmationMode.ASK)) {
                printList(mout, "installed", "re-reinstalled", installed_ignored);
            }
            mout.println("should we proceed?");
            if (!NIO.of().defaultTerminal().ask()
                    .forBoolean(NMsg.ofNtf(mout.toString()))
                    .defaultValue(true)
                    .cancelMessage(
                            NMsg.ofC("installation cancelled : %s ", nonIgnored.stream().map(NId::fullName).collect(Collectors.joining(", ")))
                    )
                    .booleanValue()) {
                throw new NCancelException(NMsg.ofC("installation cancelled: %s", nonIgnored.stream().map(NId::fullName).collect(Collectors.joining(", "))));
            }
            //force installation
            for (InstallIdInfo info : list.infos()) {
                if (info.ignored) {
                    info.ignored = false;
                    info.flags.install = true;
                    info.flags.force = true;
                }
            }
            _revisitRequirements(list);
        }
        try {
            for (InstallIdInfo info : list.infos(x -> !x.ignored)) {
                try {
                    if (doInstallOneImplUnsafe(info, list)) {
                        resultList.add(info.cacheItem.definition);
                    }
                } catch (RuntimeException ex) {
                    _LOG()
                            .log(NMsg.ofC("failed to install %s", info.id).asFine(ex)
                                    .withIntent(NMsgIntent.ALERT)
                            );
                    failedIdList.add(info.id);
                    failedErrorList.add(NException.ofUncheckedException(ex));
                    if (session.isPlainTrace()) {
                        if (!NIO.of().defaultTerminal().ask()
                                .forBoolean(NMsg.ofC("%s %s and its dependencies... Continue installation?",
                                        NMsg.ofStyledError("failed to install"),
                                        info.id))
                                .defaultValue(true)
                                .booleanValue()) {
                            NOut.println(NMsg.ofC("%s ```error installation cancelled with error:``` %s%n", info.id, ex));
                            result = new NDefinition[0];
                            return;
                        } else {
                            NOut.println(NMsg.ofC("%s ```error installation cancelled with error:``` %s%n", info.id, ex));
                        }
                    } else {
                        throw ex;
                    }
                }
            }
        } finally {
            result = resultList.toArray(new NDefinition[0]);
            failed = failedIdList.toArray(new NId[0]);
            failedReasons = failedErrorList.toArray(new RuntimeException[0]);
        }
        if (list.emptyCommand) {
            throw new NExecutionException(NMsg.ofP("missing packages to install"), NExecutionException.ERROR_1);
        }
    }

    enum DoInstallOneImplSafeResult {
        ISTALLED,
        NON_INSTALLED,
        EXIT,
    }

    private DoInstallOneImplSafeResult doInstallOneImplSafe(InstallIdInfo info, InstallIdList list) {
        try {
            if (doInstallOneImplUnsafe(info, list)) {
                resultList.add(info.cacheItem.definition);
                return DoInstallOneImplSafeResult.ISTALLED;
            }
            return DoInstallOneImplSafeResult.NON_INSTALLED;
        } catch (RuntimeException ex) {
            _LOG()
                    .log(NMsg.ofC("failed to install %s", info.id).asFine(ex)
                            .withIntent(NMsgIntent.ALERT)
                    );
            failedIdList.add(info.id);
            if (NSession.of().isPlainTrace()) {
                if (!NIO.of().defaultTerminal().ask()
                        .forBoolean(NMsg.ofC("%s %s and its dependencies... Continue installation?",
                                NMsg.ofStyledError("failed to install"),
                                info.id))
                        .defaultValue(true)
                        .booleanValue()) {
                    NOut.println(NMsg.ofC("%s ```error installation cancelled with error:``` %s%n", info.id, ex));
                    result = new NDefinition[0];
                    return DoInstallOneImplSafeResult.EXIT;
                } else {
                    NOut.println(NMsg.ofC("%s ```error installation cancelled with error:``` %s%n", info.id, ex));
                }
            } else {
                throw ex;
            }
            return DoInstallOneImplSafeResult.EXIT;
        }
    }
//    private boolean doInstallOneImplUnsafe(InstallIdInfo info, InstallIdList list) {
//        NId id = info.id;
//        List<String> cmdArgs = new ArrayList<>(args);
//        NWorkspaceExt dws = NWorkspaceExt.of();
//        if (info.flags.install) {
//            _loadIdContent(info.id, null, true, list, info.flags, NDependencyUtils.isRequiredDependency(id.toDependency()));
//            for (AbstractNInstallCmd.ConditionalArguments conditionalArgument : conditionalArguments) {
//                if (conditionalArgument.getPredicate().test(info.cacheItem.getDefinition())) {
//                    cmdArgs.addAll(conditionalArgument.getArgs());
//                }
//            }
//            installImpl(info, cmdArgs.toArray(new String[0]), info.doSwitchVersion);
//            return true;
//        } else if (info.doRequire) {
//            _loadIdContent(info.id, null, true, list, info.flags, NDependencyUtils.isRequiredDependency(id.toDependency()));
//            dws.requireImpl(info, info.doRequireDependencies, new NId[0]);
//            return true;
//        } else if (info.flags.switchVersion) {
//            dws.getInstalledRepository().setDefaultVersion(info.id);
//            return true;
//        } else if (info.ignored) {
//            return false;
//        } else {
//            throw new NUnexpectedException(NMsg.ofPlain("unexpected"));
//        }
//    }
//    NDependencyFilter ndf = NDependencyFilters.of().byRunnable();
//            if (def.getEffectiveDescriptor().isNotPresent()
//                    || (!def.getDescriptor().isNoContent() && def.getContent().isNotPresent())) {
//        // reload def
//        NFetchCmd fetch2 = NFetchCmd.of(def.getId())
//                .setDependencyFilter(NDependencyFilters.of().byRunnable())
//                .setRepositoryFilter(NRepositoryFilter.installedRepo())
//                .failFast();
//        if (requireDependencies && def.getDependencies().isPresent()) {
//            fetch2.setDependencyFilter(def.getDependencies().get().filter());
//        }
//        def = fetch2.getResultDefinition();
//    }

    public NExecutionContext createExecutionContext(NDefinition def, List<String> args) {
        //should change def to reflect install location!
        NExecutionContextBuilder cc = ws.createExecutionContext()
                .definition(def).arguments(args.toArray(new String[0])).failFast(true).temporary(false)
                .runAs(NRunAs.currentUser())// install or update always uses current user
                ;
        NArtifactCall installer = def.descriptor().installer();
        if (installer != null) {
            String scriptName = installer.scriptName();
            String scriptContent = installer.scriptContent();
            NPath installScriptPath = null;
            if (!NBlankable.isBlank(scriptName) && !NBlankable.isBlank(scriptContent)) {
                installScriptPath = NPath.ofTempIdFile(scriptName, def.id());
            }
            Map<String, String> installVars = NExecHelper.defVarMap(def, null);
            if (installScriptPath != null) {
                installScriptPath.writeString(scriptContent == null ? "" : scriptContent);
                installVars.put("NUTS_DEPLOY_INSTALL_SCRIPT", installScriptPath.toString());
            }

            // all vars are replicated as environment vars
            Map<String, String> installEnv = NExecHelper.asConstVarNames(installVars);
            //accept both namings...
            installEnv.putAll(installVars);
            cc.env(installEnv);
            cc.addExecutorOptions(
                    installer.arguments()
                            .stream().map(x -> NMsg.ofV(x, installVars
                            ).toString()).collect(Collectors.toList())
            );

            NDefinition runnerFile = null;
            NId installerId = installer.id();
            if (installerId != null) {
                // nsh is the only installer that does not need to have groupId!
                if (NBlankable.isBlank(installerId.groupId())
                        && "nsh".equals(installerId.artifactId())
                ) {
                    installerId = installerId.builder().groupId("net.thevpc.nsh").build();
                }
                //ensure installer is always well qualified!
                CoreNIdUtils.checkShortId(installerId);
                runnerFile = NSearch.of().id(installerId)
                        .dependencyFilter(NDependencyFilter.ofRunnable())
                        .latest(true)
                        .distinct(true)
                        .getResultDefinitions()
                        .findFirst().orNull();

            }
            cc.runner(runnerFile);
        }
        return cc.build();
    }

    private void prepareApplicationJava(InstallIdInfo info, NDefinition definition) {
        NDescriptor descriptor = definition.descriptor();
        NPath app = definition.content().orNull();
        if (app == null || !"jar".equals(descriptor.packaging())
                || !(descriptor.isExecutable() || descriptor.isNutsApplication() || JavaJarUtils.hasMainClass(app))) {
            return;
        }
        NDependencyFilter runtime = NDependencyFilter.ofScope(NDependencyScopePattern.RUN)
                .and(NDependencyFilter.ofOptional(false));
        List<NPath> dependencies = info.cacheItem.getDependencies().stream()
                .filter(dependency -> runtime.acceptDependency(dependency, null))
                .map(dependency -> cache.get(dependency.toId()).getDefinition())
                .filter(Objects::nonNull)
                .map(dependency -> dependency.content().orNull())
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        NVersion bytecode = JavaJarUtils.resolveRuntimeBytecodeVersion(app, dependencies);
        List<NVersion> platform = NJavaSdkUtils.javaPlatformRequirements(descriptor, bytecode != null);
        NJavaSdkUtils java = NJavaSdkUtils.of();
        NOptional<NRuntimeDistribution> selected = java.resolveApplicationJava(definition.id(), null, platform, bytecode,
                descriptor.condition().platformPreference(), true);
        if (!selected.isPresent()) {
            throw new NExecutionException(selected.message().get(), NExecutionException.ERROR_1);
        }
        java.rememberApplicationJava(definition.id(), selected.get());
    }

    public boolean doInstallOneImplUnsafe(InstallIdInfo info, InstallIdList list) {
        if (info == null) {
            return false;
        }
        NDefinition def = info.cacheItem.getDefinition();
        if (def == null) {
            return false;
        }
        if (info.ignored) {
            return false;
        }
        if (info.flags.switchVersion) {
            ws.getInstalledRepository().setDefaultVersion(info.id);
            return true;
        }
        List<String> args = new ArrayList<>();
        if (info.flags.install) {
            args = buildArgs(info);
        }
        boolean resolveInstaller = true;//info.resolveInstaller;
        fireEventBeforeInstall(def);
        NSession session = ws.getModel().workspace.currentSession();
        NPrintStream out = session.out();
        NInstallInformation newNInstallInformation = null;
        boolean remoteRepo = true;
        try {
            boolean reinstall = false;
            NInstalledRepository installedRepository = ws.getInstalledRepository();
            NWorkspaceUtils wu = NWorkspaceUtils.of();

            if (!updateMode && !info.flags.install && info.flags.require) {
                NId[] requiredFor = info.requiredForIds.toArray(new NId[0]);
                installedRepository.require(def, requiredFor, null);
                wu.events().fireOnRequire(new DefaultNInstallEvent(def, session, requiredFor, false));
                return true;
            }

            if (session.isPlainTrace()) {
                if (updateMode) {
                    NOut.println(NMsg.ofC("%s %s ...",
                            NText.ofStyled("update", NTextStyle.warn()),
                            def.id().longId()
                    ));
                } else if (info.flags.require) {
                    reinstall = def.installInformation().get().installStatus().isRequired();
                    if (reinstall) {
                        //NOut.println("re-requiring  " + id().formatter().set(def.getId().getLongNameId()).format() + " ...");
                    } else {
                        //session.out().println("requiring  " + id().formatter().set(def.getId().getLongNameId()).format() + " ...");
                    }
                } else {
                    reinstall = def.installInformation().get().installStatus().isInstalled();
                    if (reinstall) {
                        session.out().println(NMsg.ofC(
                                "%s %s ...",
                                NText.ofStyled("re-install", NTextStyles.of(NTextStyle.success(), NTextStyle.underlined())),
                                def.id().longId()
                        ));
                    } else {
                        session.out().println(NMsg.ofC("%s %s ...",
                                NText.ofStyled("install", NTextStyle.success()),
                                def.id().longId()
                        ));
                    }
                }
            }
            NExecutionContext executionContext = createExecutionContext(def, args);
            boolean redeploy = reinstall && !info.flags.require
                    && def.installInformation().get().installStatus().isInstalled();
            if (redeploy) {
                // Resolve replacement content before removing the currently deployed copy.
                info.cacheItem.revalidate(true);
                def = info.cacheItem.getDefinition();
            }
            if ((info.flags.install || updateMode) && !info.flags.require && !info.flags.deployOnly) {
                prepareApplicationJava(info, def);
            }
            if (redeploy) {
                uninstallImpl(info, resolveInstaller, true, false, false, executionContext);
                executionContext = createExecutionContext(def, args);
            }
            info.oldDef = reloadOldDef(info);
            out.flush();
            if (def.content().isPresent() || def.descriptor().isNoContent()) {
                NInstallInformation before = installedRepository.getInstallInformation(executionContext.definition().id());
                if (updateMode || info.flags.install) {
                    newNInstallInformation = installedRepository.deploy(executionContext.definition());
                    newNInstallInformation = installedRepository.install(executionContext.definition());
                    if (info.flags.require) {
                        newNInstallInformation = installedRepository.require(executionContext.definition(), info.requiredForIds.toArray(new NId[0]), null);
                    }
                } else if (info.flags.deployOnly) {
                    newNInstallInformation = installedRepository.deploy(executionContext.definition());
                }
                if (info.flags.switchVersion) {
                    installedRepository.setDefaultVersion(def.id());
                }
                if (before != null && newNInstallInformation != null) {
                    DefaultNInstallInfo after = new DefaultNInstallInfo(newNInstallInformation);
                    after.setWasInstalled(before.isWasInstalled());
                    after.setWasRequired(before.isWasRequired());
                    newNInstallInformation = after;
                }
                //now should reload definition from install repo
                NFetch fetch2 = NFetch.of(executionContext.definition().id())
                        .dependencyFilter(NDependencyFilter.ofRunnable())
                        .repositoryFilter(NRepositoryFilter.ofInstalledRepo())
                        .failFast(true);
                if (def.dependencies().isPresent()
                        && def.dependencies().get().filter() != null
                ) {
                    fetch2.dependencyFilter(def.dependencies().get().filter());
                }
                //update definition in the execution context
                NDefinition defOnInstallRepo = fetch2.getResultDefinition();
                // refresh env vars: nutsIdContentPath now points to the deployed location
                Map<String, String> refreshedEnv = new LinkedHashMap<>(executionContext.env());
                refreshedEnv.putAll(NExecHelper.defVarMap(defOnInstallRepo, null));
                executionContext = new DefaultNExecutionContextBuilder(executionContext).definition(defOnInstallRepo).env(refreshedEnv).build();
                NRepository rep = ws.getRepository(def.repositoryUuid()).orNull();
                remoteRepo = rep == null || rep.isRemote();
                if (updateMode) {
                    NInstallerComponent installerComponent = null;
                    if (resolveInstaller) {
                        installerComponent = ws.getInstaller(executionContext);
                    }
                    RuntimeException updateError = null;
                    if (installerComponent != null) {
                        try {
                            installerComponent.update(executionContext);
                        } catch (NReadOnlyWorkspaceException ex) {
                            throw ex;
                        } catch (Exception ex) {
                            if (session.isPlainTrace()) {
                                out.println(NMsg.ofC("%s ```error failed``` to update : %s.", def.id(), ex));
                            }
                            updateError = new NExecutionException(
                                    NMsg.ofC("unable to update %s", def.id()),
                                    ex);
                        }
                    }
                    ws.getModel().recomm.trackRecommendationsAsync(new RequestQueryInfo(defOnInstallRepo.id().toString(), updateError), NRecommendationPhase.UPDATE, updateError != null);
                    if (updateError != null) {
                        throw updateError;
                    }
                } else if (info.flags.install) {
                    NInstallerComponent installerComponent = null;
                    if (resolveInstaller) {
                        installerComponent = ws.getInstaller(executionContext);
                    }
                    if (installerComponent != null) {
                        RuntimeException updateError = null;
                        try {
                            installerComponent.install(executionContext);
                        } catch (NReadOnlyWorkspaceException ex) {
                            throw ex;
                        } catch (RuntimeException ex) {
                            if (session.isPlainTrace()) {
                                out.println(NMsg.ofC("```error error: failed to install``` %s: %s.", def.id(), ex));
                            }
                            try {
                                installedRepository.uninstall(executionContext.definition());
                            } catch (Exception ex2) {
                                ws.getModel().LOG
                                        .log(NMsg.ofC("failed to uninstall  %s", executionContext.definition().id()).asFine(ex));
                                //ignore if we could not uninstall
                            }
                            updateError = new NExecutionException(NMsg.ofC("unable to install %s", def.id()), ex);
                        }
                        ws.getModel().recomm.trackRecommendationsAsync(new RequestQueryInfo(def.id().toString(), updateError), NRecommendationPhase.INSTALL, updateError != null);
                    }
                }
            } else {
                throw new NExecutionException(
                        NMsg.ofC("unable to install %s: unable to locate content", def.id()),
                        NExecutionException.ERROR_2);
            }

            switch (def.descriptor().idType()) {
                case API: {
                    ws.getModel().configModel.prepareBootClassPathConf(NIdType.API, def.id(),
                            null
                            , null, true, false);
                    break;
                }
                case RUNTIME:
                case EXTENSION: {
                    ws.getModel().configModel.prepareBootClassPathConf(
                            def.descriptor().idType(),
                            def.id(),
                            null
                            , null, true, true);
                    break;
                }
            }
            if (updateMode) {
                wu.events().fireOnUpdate(new DefaultNUpdateEvent(info.oldDef, def, session, reinstall));
            } else if (info.flags.install) {
                wu.events().fireOnInstall(new DefaultNInstallEvent(def, session, new NId[0], reinstall));
            }
            if (def.descriptor().idType() == NIdType.EXTENSION) {
                NExtensionListHelper h = new NExtensionListHelper(
                        session.workspace().apiId(),
                        ws.getConfigModel().getStoredConfigBoot().getExtensions())
                        .save();
                NDependencies nDependencies = null;
                if (!def.dependencies().isPresent()) {
                    nDependencies = NFetch.of(def.id())
                            .dependencyFilter(NDependencyFilter.ofRunnable())
                            .getResultDefinition().dependencies().get();
                } else {
                    nDependencies = def.dependencies().get();
                }
                h.add(def.id(), nDependencies.transitiveWithSource().toList());
                ws.getConfigModel().getStoredConfigBoot().setExtensions(h.getConfs());
                ws.getConfigModel().fireConfigurationChanged("extensions", ConfigEventType.BOOT);
            }
        } catch (RuntimeException ex) {
            NDefinition finalDef2 = def;
            ws.getModel().recomm.trackRecommendationsAsync(new RequestQueryInfo(finalDef2.id().toString(), ex), info.flags.update ? NRecommendationPhase.UPDATE : NRecommendationPhase.INSTALL, true);
            throw ex;
        }
        if (session.isPlainTrace()) {
            String setAsDefaultString = "";
            if (info.flags.switchVersion) {
                setAsDefaultString = " set as " + NTextBuilder.of().append("default", NTextStyle.primary1()) + ".";
            }
            if (newNInstallInformation != null
                    && (newNInstallInformation.isJustInstalled()
                    || newNInstallInformation.isJustRequired())) {
                NText installedString = null;
                if (newNInstallInformation != null) {
                    if (newNInstallInformation.isJustReInstalled()) {
                        installedString = NText.ofStyled("re-install", NTextStyles.of(NTextStyle.success(), NTextStyle.underlined()));
                    } else if (newNInstallInformation.isJustInstalled()) {
                        installedString = NText.ofStyled("install", NTextStyle.success());
                    } else if (newNInstallInformation.isJustReRequired()) {
                        installedString = NText.ofStyled("re-require", NTextStyles.of(NTextStyle.info(), NTextStyle.underlined()));
                    } else if (newNInstallInformation.isJustRequired()) {
                        installedString = NText.ofStyled("require", NTextStyle.info());
                    }
                }
                if (installedString != null) {
                    //(reinstalled ? "re-installed" : "installed")
                    if (def.content().isNotPresent()) {
                        //this happens when deploying a 'pom' artifact
                        if (session.isPlainTrace()) {
                            out.println(NMsg.ofC("%s %s from %s repository (%s).%s",
                                    installedString,
                                    def.id().longId(),
                                    remoteRepo ? "remote" : "local",
                                    def.repositoryName(),
                                    NText.of(setAsDefaultString)
                            ));
                        }
                    } else if (!def.content().get().isUserCache()) {
                        if (def.content().get().isUserTemporary()) {
                            if (session.isPlainTrace()) {
                                out.println(NMsg.ofC("%s %s from %s repository (%s) temporarily file %s.%s",
                                        installedString,
                                        def.id().longId(),
                                        remoteRepo ? "remote" : "local",
                                        def.repositoryName(),
                                        def.content().orNull(),
                                        NText.of(setAsDefaultString)
                                ));
                            }
                        } else {
                            if (session.isPlainTrace()) {
                                out.println(NMsg.ofC("%s %s from %s repository (%s).%s", installedString,
                                        def.id().longId(),
                                        remoteRepo ? "remote" : "local",
                                        def.repositoryName(),
                                        NText.of(setAsDefaultString)));
                            }
                        }
                    } else {
                        if (def.content().get().isUserTemporary()) {
                            if (session.isPlainTrace()) {
                                out.println(NMsg.ofC("%s %s from %s repository (%s) temporarily file %s.%s",
                                        installedString,
                                        def.id().longId(),
                                        remoteRepo ? "remote" : "local",
                                        def.repositoryName(),
                                        def.content().orNull(),
                                        NText.of(setAsDefaultString)));
                            }
                        } else {
                            if (session.isPlainTrace()) {
                                out.println(NMsg.ofC("%s %s from %s repository (%s).%s",
                                        installedString,
                                        def.id().longId(),
                                        remoteRepo ? "remote" : "local",
                                        def.repositoryName(),
                                        NText.of(setAsDefaultString)
                                ));
                            }
                        }
                    }
                }
            } else {
                String installedString = null;
                if (newNInstallInformation != null) {
                    if (newNInstallInformation.isJustReInstalled()) {
                        installedString = "re-installed";
                    } else if (newNInstallInformation.isJustInstalled()) {
                        installedString = "installed";
                    } else if (newNInstallInformation.isJustReRequired()) {
                        installedString = "re-required";
                    } else if (newNInstallInformation.isJustRequired()) {
                        installedString = "required";
                    }
                }
                if (installedString != null) {
                    if (session.isPlainTrace()) {
                        out.println(NMsg.ofC("%s  %s %s.%s",
                                installedString,
                                def.id().longId(),
                                NText.ofStyled("successfully", NTextStyle.success()),
                                NText.of(setAsDefaultString)
                        ));
                    }
                }
            }
        }
        return true;
    }

    private List<String> buildArgs(InstallIdInfo info) {
        List<String> cmdArgs = new ArrayList<>();
        cmdArgs.addAll(args);
        for (AbstractNInstall.ConditionalArguments conditionalArgument : conditionalArguments) {
            if (conditionalArgument.getPredicate().test(info.cacheItem.getDefinition())) {
                cmdArgs.addAll(conditionalArgument.getArgs());
            }
        }
        return cmdArgs;
    }

    private NDefinition reloadOldDef(InstallIdInfo info) {
        NDefinition def = info.cacheItem.getDefinition();
        NDefinition oldDef = null;
        if (updateMode) {
            switch (def.descriptor().idType()) {
                case API: {
                    oldDef = NFetch.of(NId.getApi(Nuts.version()).get())
                            .dependencyFilter(NDependencyFilter.ofRunnable())
                            .fetchStrategy(NFetchStrategy.ONLINE)
                            .failFast(false).getResultDefinition();
                    break;
                }
                case RUNTIME: {
                    oldDef = NFetch.of(ws.runtimeId())
                            .dependencyFilter(NDependencyFilter.ofRunnable())
                            .fetchStrategy(NFetchStrategy.ONLINE)
                            .failFast(false).getResultDefinition();
                    break;
                }
                default: {
                    oldDef = NSearch.of().addId(def.id().shortId())
                            .dependencyFilter(NDependencyFilter.ofRunnable())
                            .definitionFilter(NDefinitionFilter.ofDeployed(true))
                            .failFast(false).getResultDefinitions()
                            .findFirst().orNull();
                    break;
                }
            }
        }
        return oldDef;
    }

    private void fireEventBeforeInstall(NDefinition def) {
        try {
            if (def == null) {
                return;
            }
            SafeRecommendationConnector recomm = ws.getModel().recomm;
            if (recomm != null) {
                // async prefetch: must not block install/update; server side may be unavailable
                recomm.trackRecommendationsAsync(
                        new RequestQueryInfo(def.id().toString()),
                        updateMode ? NRecommendationPhase.UPDATE : NRecommendationPhase.INSTALL,
                        false
                );
            }
        } catch (Exception ignored) {
            // recommendation tracking must never block or break install/update
        }
    }


    private void printList(NPrintStream out, String skind, String saction, List<NId> all) {
        if (!all.isEmpty()) {
            NSession session = NSession.of();
            if (NOut.isPlain()) {
                NText kind = NText.ofStyled(skind, NTextStyle.primary2());
                NText action =
                        NText.ofStyled(saction,
                                saction.equals("set as default") ? NTextStyle.primary3() :
                                        saction.equals("ignored") ? NTextStyle.pale() :
                                                NTextStyle.primary1()
                        );
                NTextBuilder msg = NTextBuilder.of();
                msg.append("the following ")
                        .append(kind).append(" ").append((all.size() > 1 ? "artifacts are" : "artifact is"))
                        .append(" going to be ").append(action)
                        .append(" : ")
                        .append("\n      ")
                        .appendJoined(
                                NText.ofPlain("\n      "),
                                all.stream().map(x
                                                -> NText.of(
                                                x.builder().build()
                                        )
                                ).collect(Collectors.toList())
                        );
                out.println(msg);
            } else {
                session.eout().add(NElement.ofObjectBuilder()
                        .set("command", "warning")
                        .set("artifact-kind", skind)
                        .set("action-warning", saction)
                        .set("artifacts", NElement.ofArrayBuilder().addAll(
                                all.stream().map(x -> x.toString()).toArray(String[]::new)
                        ).build())
                        .build()
                );
            }
        }
    }

    protected NLog _LOG() {
        return NLog.of(getClass());
    }


    public void uninstallImpl(InstallIdInfo def,
                              boolean runInstaller,
                              boolean deleteFiles,
                              boolean eraseFiles,
                              boolean traceBeforeEvent,
                              NExecutionContext cc) {
        NPrintStream out = CoreIOUtils.resolveOut();
        NDefinition definition = def.cacheItem.getDefinition();
        if (runInstaller) {
            NInstallerComponent installerComponent = ws.getInstaller(cc);
            if (installerComponent != null) {
                NExecutionContext executionContext = ws.createExecutionContext()
                        .definition(definition)
                        .arguments(buildArgs(def).toArray(new String[0]))
                        .failFast(true)
                        .temporary(false)
                        .runAs(NRunAs.currentUser())//uninstall always uses current user
                        .build();
                installerComponent.uninstall(executionContext, eraseFiles);
            }
        }

        ws.getInstalledRepository().uninstall(definition);
        NId id = definition.id();
        if (deleteFiles) {
            for (NStoreType type : new NStoreType[]{NStoreType.BIN, NStoreType.LIB, NStoreType.LOG, NStoreType.CACHE,
                    eraseFiles ? NStoreType.VAR : null, eraseFiles ? NStoreType.CONF : null}) {
                if (type != null) {
                    NPath p = NPath.of(NStoreKey.of(id).type(type));
                    if (p.exists()) {
                        p.deleteTree();
                    }
                }
            }
        }

        if (definition.descriptor().idType() == NIdType.EXTENSION) {
            NExtensionListHelper h = new NExtensionListHelper(
                    ws.apiId(),
                    ws.getConfigModel().getStoredConfigBoot().getExtensions())
                    .save();
            h.remove(id);
            ws.getConfigModel().getStoredConfigBoot().setExtensions(h.getConfs());
            ws.getConfigModel().fireConfigurationChanged("extensions", ConfigEventType.BOOT);
        }
        if (traceBeforeEvent && NSession.of().isPlainTrace()) {
            out.println(NMsg.ofC("%s uninstalled %s", id, NText.ofStyled(
                    "successfully", NTextStyle.success()
            )));
        }
        NWorkspaceUtils.of().events().fireOnUninstall(new DefaultNInstallEvent(definition, NSession.of(), new NId[0], eraseFiles));
    }
}
