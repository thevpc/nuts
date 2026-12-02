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
package net.thevpc.nuts.boot;

import net.thevpc.nuts.boot.core.NAnyBootAwareExceptionBase;
import net.thevpc.nuts.boot.core.NExceptionWithExitCodeBase;
import net.thevpc.nuts.boot.core.NWorkspaceBase;
import net.thevpc.nuts.boot.internal.NBootVersion;
import net.thevpc.nuts.boot.internal.cmdline.*;
import net.thevpc.nuts.boot.internal.util.*;
import net.thevpc.nuts.boot.internal.util.NReservedErrorInfo;
import net.thevpc.nuts.boot.internal.util.NBootErrorInfoList;
import net.thevpc.nuts.boot.internal.maven.NReservedMavenUtilsBoot;
import net.thevpc.nuts.boot.internal.util.NBootPath;

import java.io.*;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Loads the runtime and its bootstrap dependencies, then delegates workspace
 * creation and maintenance to the runtime provider.
 *
 * @author thevpc
 * @app.category SPI Base
 * @since 0.5.4
 */
public final class NBootWorkspaceImpl implements NBootWorkspace {
    public static final boolean DEFAULT_PREVIEW = true;
    private final Instant creationTime = Instant.now();
    private NBootOptionsInfo options;
    private final NBootContext bContext = new NBootContext();
    private final NBootRepositoryDB repositoryDB = new NBootRepositoryDB();
    private final Function<String, String> pathExpansionConverter = key -> {
        if ("workspace".equals(key)) {
            return options.workspace();
        }
        return "user.home".equals(key) ? System.getProperty("user.home") : "${" + key + "}";
    };
    private int newInstanceRequirements = 0;
    //private Set<NRepositoryLocationBoot> parsedBootRuntimeDependenciesRepositories;
    private Set<NBootRepositoryLocation> parsedBootRuntimeRepositories;
    private boolean preparedWorkspace;
    private boolean usingWorkspaceRuntimeRecord;
    private boolean repairingWorkspaceRuntime;
    Boolean runtimeLoaded;
    NBootDependency runtimeLoadedId;
    NBootArguments unparsedOptions;
    NWorkspaceBase loadedWorkspace;
    Runnable exceptionRunnable;
    NBootCompleteRequest complete;

    public NBootWorkspaceImpl(NBootArguments userOptionsUnparsed0) {
        bContext.runWith(() -> {
            NBootArguments userOptionsUnparsed = userOptionsUnparsed0;
            if (userOptionsUnparsed == null) {
                userOptionsUnparsed = new NBootArguments();
            }
            NBootOptionsInfo userOptions = new NBootOptionsInfo();
            try {
                this.unparsedOptions = userOptionsUnparsed;
                userOptions.stdin(userOptionsUnparsed.in());
                userOptions.stdout(userOptionsUnparsed.out());
                userOptions.stderr(userOptionsUnparsed.err());
                userOptions.creationTime(userOptionsUnparsed.startTime());
                NBootContext.context().log = new NBootLog(userOptions);
                if (userOptionsUnparsed.complete() != null) {
                    this.complete = userOptionsUnparsed.complete();
                }

                List<String> aargs = new ArrayList<>();
                if (!userOptionsUnparsed.isSkipInherited()) {
                    aargs.addAll(Arrays.asList(NBootCmdLine.parseDefault(NBootUtils.trim(System.getenv("NUTS_BOOT_ARGS")))));
                    aargs.addAll(Arrays.asList(NBootCmdLine.parseDefault(NBootUtils.trim(System.getProperty("nuts.args")))));
                }
                if (userOptionsUnparsed.optionArgs() != null) {
                    for (String appArg : userOptionsUnparsed.optionArgs()) {
                        if (appArg != null) {
                            aargs.add(appArg);
                        }
                    }
                }
                NBootWorkspaceCmdLineParser.denullProperties(userOptions);
                try {
                    NBootWorkspaceCmdLineParser.parseNutsArguments(aargs.toArray(new String[0]), userOptions);
                } catch (NBootException e) {
                    if (complete != null) {
                        //just ignore...
                    } else {
                        throw e;
                    }
                }
                if (NBootUtils.firstNonNull(userOptions.skipErrors(), false)) {
                    StringBuilder errorMessage = new StringBuilder();
                    if (userOptions.errors() != null) {
                        for (String s : userOptions.errors()) {
                            errorMessage.append(s).append("\n");
                        }
                    }
                    errorMessage.append(NBootI18n.of("Try 'nuts --help' for more information."));
                    NBootContext.log().warn(NBootMsg.ofC(NBootI18n.of("Skipped Error : %s"), errorMessage));
                }
                if (userOptionsUnparsed.appArgs() != null) {
                    userOptions.applicationArguments().addAll(Arrays.asList(userOptionsUnparsed.appArgs()));
                }
                if (complete != null) {
                    userOptions.bot(true);
                    if (NBootUtils.sameEnum(NBootUtils.firstNonNull(userOptions.confirm(), "ASK"), "ASK")) {
                        userOptions.confirm("ERROR");
                    }
                    userOptions.openMode("OPEN_OR_NULL");
                }
                if(userOptions.customOptions()==null){
                    userOptions.customOptions(new ArrayList<>());
                }
                this.options = userOptions.copy();
                NBootContext bootContext = NBootContext.context();
                bootContext.connectionTimout = options.customOptions().stream().map(x -> NBootArg.of(x)).filter(x -> Objects.equals(x.optionName(), "---connection-timeout")).map(x -> x.intValue())
                        .filter(x -> x != null)
                        .findFirst().orElse(null);
                bootContext.connectionReadTimeout = options.customOptions().stream().map(x -> NBootArg.of(x)).filter(x -> Objects.equals(x.optionName(), "---connection-read-timeout")).map(x -> x.intValue())
                        .filter(x -> x != null)
                        .findFirst().orElse(null);
                this.postInit();
            } catch (Exception e) {
                NBootErrorInfoList li = new NBootErrorInfoList();
                li.add(new NReservedErrorInfo(null, null, null, NBootMsg.ofC("unexpected error :%s", NBootUtils.getErrorMessage(e)), e));
                NBootOptionsInfo currOptions = options == null ? userOptions : options;
                logError(new URL[0], li, currOptions);
                throw new NBootException(NBootMsg.ofC(NBootI18n.of("unable to initialize boot %s#%s : %s"), NBootConstants.Ids.NUTS_API,
                        NBootUtils.firstNonNull(currOptions.apiVersion(),NUTS_BOOT_VERSION)
                        , e));
            }
        });
    }

    public NBootWorkspaceImpl(NBootOptionsInfo options0) {
        bContext.runWith(() -> {
            NBootOptionsInfo options = options0;
            if (options == null) {
                options = new NBootOptionsInfo();
            }
            NBootContext.context().log = new NBootLog(options);
            this.options = options;
            this.postInit();
        });
    }


    public NBootArguments bootArguments() {
        return unparsedOptions;
    }

    public NBootOptionsInfo options() {
        return options;
    }

    private void postInit() {
        bContext.runWith(() -> {
            if (options == null) {
                options = new NBootOptionsInfo();
            }
            if (this.options.creationTime() == null) {
                this.options.creationTime(creationTime);
            }
            NBootContext.log().setOptions(this.options);
        });
    }

    private static final class ApiDigestHolder {
        static final String apiDigest = NBootUtils.resolveNutsIdDigest();
    }

    /**
     * current nuts version, loaded from pom file
     *
     * @return current nuts version
     */
    private static String getApiDigestOrInternal() {
        return ApiDigestHolder.apiDigest == null ? "<internal>" : ApiDigestHolder.apiDigest;
    }

    public boolean hasUnsatisfiedRequirements() {
        prepareWorkspace();
        return newInstanceRequirements != 0;
    }

    public void runNewProcess(NBootCompleteCmdlineRequest cmdComplete) {
        String[] processCmdLine = createProcessCmdLine();
        int result;
        try {
//            if (nLog != null) {
//                nLog.with().level(Level.FINE).verbStart().log(NMsgBoot.ofC("start new process : %s", NCmdLine.of(processCmdLine)));
//            } else {
            NBootContext.log().log(Level.FINE, NBootLog.INTENT_START, NBootMsg.ofC("start new process : %s", new NBootCmdLine(processCmdLine)));
//            }
            result = new ProcessBuilder(processCmdLine).inheritIO().start().waitFor();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new NBootException(NBootMsg.ofPlain(NBootI18n.of("interrupted while waiting for new nuts process")), ex);
        } catch (IOException ex) {
            throw new NBootException(NBootMsg.ofPlain(NBootI18n.of("failed to run new nuts process")), ex);
        }
        if (result != 0) {
            throw new NBootException(NBootMsg.ofC(NBootI18n.of("failed to exec new process. returned %s"), result), result);
        }
    }

    /**
     * whether the local maven repository ({@code maven-local}) may be used to
     * resolve the nuts-runtime artifact and its dependencies. Defaults to
     * {@code true} unless {@code --local-maven=false} was specified.
     *
     * @param options current boot options
     * @return true if the local maven repository may be used
     */
    static boolean includeLocalMaven(NBootOptionsInfo options) {
        return options.localMaven() == null || options.localMaven();
    }

    /**
     * repositories used to locale nuts-runtime artifact or its dependencies
     *
     * @return repositories
     */
    public Set<NBootRepositoryLocation> resolveBootRuntimeRepositories() {
        return bContext.callWith(() -> {
            if (parsedBootRuntimeRepositories != null) {
                return parsedBootRuntimeRepositories;
            }
            NBootLog log = NBootContext.log();
            List<String> initRepositories = options.bootRepositories();
            List<String> repositories = options.repositories();
            log.log(Level.FINE, NBootLog.INTENT_START, NBootMsg.ofC(NBootI18n.of("resolving boot repositories to load nuts-runtime from options : selection is %s and init is %s"),
                    repositories == null ? "[]" : repositories.toString(),
                    initRepositories == null ? "[]" : initRepositories));

            NBootRepositorySelector[] available = NBootRepositorySelectorList.of(initRepositories, repositoryDB).toArray();
            NBootRepositoryLocation[] result;
            if (available.length == 0) {
                //no previous config, use defaults!
                List<NBootRepositorySelector> drs = new ArrayList<>();
                List<String> tags = new ArrayList<>();
                tags.add(NBootConstants.RepoTags.MAIN);
                if (options.previewRepo() != null) {
                    if (options.previewRepo()) {
                        tags.add(NBootConstants.RepoTags.PREVIEW);
                    }
                } else if (DEFAULT_PREVIEW) {
                    tags.add(NBootConstants.RepoTags.PREVIEW);
                }
                for (String s : repositoryDB.findByAnyTag(tags.toArray(new String[0]))) {
                    if ("maven".equals(s)) {
                        if (!includeLocalMaven(options)) {
                            continue;
                        }
                    }
                    drs.add(new NBootRepositorySelector("INCLUDE", NBootRepositoryLocation.of(s, repositoryDB)));
                }
                available = drs.toArray(new NBootRepositorySelector[0]);
            }

            NBootRepositorySelectorList bootRepositoriesSelector = NBootRepositorySelectorList.of(repositories, repositoryDB);

            result = bootRepositoriesSelector.resolve(Arrays.stream(available).map(x -> NBootRepositoryLocation.of(x.name(), x.url())).toArray(NBootRepositoryLocation[]::new), repositoryDB);
            Set<NBootRepositoryLocation> rr = Arrays.stream(result).collect(Collectors.toCollection(LinkedHashSet::new));
//        if (dependencies) {
//            parsedBootRuntimeDependenciesRepositories = rr;
//        } else {
            parsedBootRuntimeRepositories = rr;
//        }
            log.log(Level.FINE, NBootLog.INTENT_START, NBootMsg.ofC(NBootI18n.of("resolved boot repositories to load nuts-runtime as %s"),
                    parsedBootRuntimeRepositories
            ));
            return rr;
        });
    }

    public String[] createProcessCmdLine() {
        return bContext.callWith(() -> {
            prepareWorkspace();
            NBootLog log = NBootContext.log();
            log.log(Level.FINE, NBootLog.INTENT_START, NBootMsg.ofC(NBootI18n.of("running version %s.  %s"), options.apiVersion(), getRequirementsHelpString(true)));
            String defaultWorkspaceLibFolder = options.workspace() == null
                    ? Files.createTempDirectory("nuts-api-").toString()
                    : NBootWorkspaceLocator.artifactDirectory(Paths.get(options.workspace())).toString();
            List<NBootRepositoryLocation> repos = new ArrayList<>();
            repos.add(NBootRepositoryLocation.of("nuts@" + defaultWorkspaceLibFolder));
            Collection<NBootRepositoryLocation> bootRepositories = resolveBootRuntimeRepositories();
            repos.addAll(bootRepositories);
            NBootErrorInfoList errorList = new NBootErrorInfoList();
            File file = NReservedMavenUtilsBoot.resolveOrDownloadJar(NBootDependency.ofApi(options.apiVersion()), repos.toArray(new NBootRepositoryLocation[0]),
                    NBootRepositoryLocation.of("nuts@" + defaultWorkspaceLibFolder), false, options.expireTime(), errorList);
            if (file == null) {
                errorList.addFirst(NBootMsg.ofC(NBootI18n.of("unable to load nuts %s"), options.apiVersion()));
                logError(null, errorList, options);
                throw new NBootException(NBootMsg.ofC(NBootI18n.of("unable to load %s#%s"), NBootConstants.Ids.NUTS_API, options.apiVersion()));
            }

            List<String> cmd = new ArrayList<>();
            String jc = options.javaCommand();
            if (jc == null || jc.trim().isEmpty()) {
                jc = NBootUtils.resolveJavaCommand(null);
            }
            cmd.add(jc);
            boolean showCommand = false;
            for (String c : NBootCmdLine.parseDefault(options.javaOptions())) {
                if (!c.isEmpty()) {
                    if (c.equals("--show-command")) {
                        showCommand = true;
                    } else {
                        cmd.add(c);
                    }
                }
            }
            cmd.add("-jar");
            cmd.add(file.getPath());
            cmd.addAll(asCmdLine(options, new NBootWorkspaceOptionsConfig().setCompact(true).setApiVersion(options.apiVersion())).toStringList());
            if (showCommand) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < cmd.size(); i++) {
                    String s = cmd.get(i);
                    if (i > 0) {
                        sb.append(" ");
                    }
                    sb.append(s);
                }
                log.log(Level.FINE, NBootLog.INTENT_START, NBootMsg.ofC(NBootI18n.of("[exec] %s"), sb));
            }
            return cmd.toArray(new String[0]);
        });
    }

    private NBootCmdLine asCmdLine(NBootOptionsInfo cc, NBootWorkspaceOptionsConfig conf0) {
        return bContext.callWith(() -> {
            NBootWorkspaceOptionsConfig conf = conf0;
            if (conf == null) {
                conf = new NBootWorkspaceOptionsConfig();
            }
            NBootWorkspaceCmdLineFormatter a = new NBootWorkspaceCmdLineFormatter(
                    conf
                    ,
                    cc
            );
            return a.toCmdLine();
        });
    }

    private boolean isRuntimeLoaded() {
        if (runtimeLoaded == null) {
            runtimeLoaded = false;
            try {
                Class<?> c = Class.forName("net.thevpc.nuts.runtime.standalone.workspace.DefaultNWorkspace", false, getContextClassLoader());
                String runtimeVersionString = (String) c.getField("RUNTIME_VERSION").get(null);
                runtimeLoadedId = NBootDependency.of(NBootConstants.Ids.NUTS_GROUP_ID,NBootConstants.Ids.NUTS_RUNTIME_ARTIFACT_ID,runtimeVersionString);
                runtimeLoaded = true;
            } catch (Exception ex) {
                //
            }
        }
        return runtimeLoaded;
    }

    @SuppressWarnings("unchecked")
    private synchronized boolean prepareWorkspace() {
        return bContext.callWith(() -> {
            NBootLog log = NBootContext.log();
            if (!preparedWorkspace) {
                String isolationLevel = NBootUtils.firstNonBlank(options.isolationLevel(), "SYSTEM");
                if (log.isLoggable(Level.CONFIG)) {
                    log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofC(NBootI18n.of("bootstrap Nuts version %s %s digest %s..."), NBootWorkspaceImpl.NUTS_BOOT_VERSION,
                            NBootUtils.sameEnum(isolationLevel, "SYSTEM") ? "" :
                                    NBootUtils.sameEnum(isolationLevel, "USER") ? " (user mode)" :
                                    NBootUtils.sameEnum(isolationLevel, "CONFINED") ? " (confined mode)" :
                                    NBootUtils.sameEnum(isolationLevel, "SANDBOX") ? " (sandbox mode)" :
                                    NBootUtils.sameEnum(isolationLevel, "MEMORY") ? " (in-memory mode)"
                                    : " (unsupported mode " + isolationLevel + ")",
                            getApiDigestOrInternal()));
                    log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofPlain("boot-class-path:"));
                    for (String s : NBootUtils.split(System.getProperty("java.class.path"), File.pathSeparator, true, true)) {
                        log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofC("                  %s", s));
                    }
                    ClassLoader thisClassClassLoader = getClass().getClassLoader();
                    log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofC("class-loader: %s", thisClassClassLoader));
                    for (URL url : NBootUtils.resolveClasspathURLs(thisClassClassLoader, false)) {
                        log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofC("                 %s", url));
                    }
                    ClassLoader tctxloader = Thread.currentThread().getContextClassLoader();
                    if (tctxloader != null && tctxloader != thisClassClassLoader) {
                        log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofC("thread-class-loader: %s", tctxloader));
                        for (URL url : NBootUtils.resolveClasspathURLs(tctxloader, false)) {
                            log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofC("                 %s", url));
                        }
                    }
                    ClassLoader contextClassLoader = getContextClassLoader();
                    log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofC("ctx-class-loader: %s", contextClassLoader));
                    if (contextClassLoader != null && contextClassLoader != thisClassClassLoader) {
                        for (URL url : NBootUtils.resolveClasspathURLs(contextClassLoader, false)) {
                            log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofC("                 %s", url));
                        }
                    }
                    log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofPlain("system-properties:"));
                    Map<String, String> m = new LinkedHashMap<>((Map) System.getProperties());
                    int max = m.keySet().stream().mapToInt(String::length).max().getAsInt();
                    for (String k : new TreeSet<String>(m.keySet())) {
                        log.log(Level.CONFIG, NBootLog.INTENT_START, NBootMsg.ofC("    %s = %s", NBootUtils.formatAlign(k, max, NBootPositionTypeBoot.FIRST), NBootUtils.formatStringLiteral(m.get(k))));
                    }
                }
                String selector = options.workspace();
                boolean system = Boolean.TRUE.equals(options.system());
                if (NBootUtils.sameEnum(isolationLevel, "SANDBOX")) {
                    if (system || !NBootUtils.isBlank(selector)
                            || (!NBootUtils.isBlank(options.storeStrategy()) && !NBootUtils.sameEnum(options.storeStrategy(), "STANDALONE"))) {
                        throw new NBootException(NBootMsg.ofPlain("sandbox mode requires its own workspace and store layout"));
                    }
                    try {
                        Path sandbox = Files.createTempDirectory("nuts-sandbox-");
                        options.workspace(sandbox.toString());
                    } catch (IOException ex) {
                        throw new NBootException(NBootMsg.ofPlain("unable to create a workspace sandbox"), ex);
                    }
                } else if (NBootUtils.sameEnum(isolationLevel, "MEMORY")) {
                    options.workspace(null);
                } else {
                    String localSelector = NBootUtils.isRemoteWorkspaceLocation(selector) ? "remote-bootstrap" : selector;
                    options.workspace(NBootWorkspaceLocator.resolve(localSelector, system).toString());
                }
                if (system && Boolean.TRUE.equals(options.reset()) && !NBootUtils.sameEnum(isolationLevel, "SYSTEM")) {
                    throw new NBootException(NBootMsg.ofC("invalid option 'global' in %s mode", isolationLevel));
                }
                if (useWorkspaceRuntimeRecord()) {
                    options.javaCommand(null);
                    options.javaOptions(null);
                    newInstanceRequirements = 0;
                    preparedWorkspace = true;
                    return true;
                }
                selectApiVersion();
                newInstanceRequirements = checkRequirements(true);
                if (newInstanceRequirements == 0) {
                    resolveRuntimeDescriptor();
                }
                if (newInstanceRequirements == 0) {
                    options.javaCommand(null);
                    options.javaOptions(null);
                }
                preparedWorkspace = true;
                return true;
            }
            return false;
        });
    }

    private void selectApiVersion() {
        if (Boolean.TRUE.equals(options.inherited()) || NBootUtils.isBlank(options.apiVersion())) {
            options.apiVersion(NUTS_BOOT_VERSION);
            return;
        }
        NBootVersion apiVersion = NBootVersion.of(options.apiVersion());
        if (apiVersion.isLatestVersion() || apiVersion.isReleaseVersion()) {
            NBootDependency selected = NReservedMavenUtilsBoot.resolveLatestMavenId(
                    NBootDependency.ofApi(""), null, resolveBootRuntimeRepositories(), options);
            if (selected == null) {
                throw new NBootException(NBootMsg.ofPlain("unable to resolve the requested Nuts API version"));
            }
            options.apiVersion(selected.version());
        }
    }

    private void resolveRuntimeDescriptor() {
        if (isRuntimeLoaded()) {
            if (options.runtimeId() != null && !runtimeLoadedId.equals(NBootDependency.of(options.runtimeId()))) {
                throw new NBootException(NBootMsg.ofC("requested runtime %s but the parent loader provides %s",
                        options.runtimeId(), runtimeLoadedId));
            }
            options.runtimeId(runtimeLoadedId.toString());
            return;
        }
        options.bootRepositories(resolveBootRuntimeRepositories().stream()
                .map(NBootRepositoryLocation::toString).collect(Collectors.toList()));
        if (options.runtimeId() == null) {
            NBootDependency selected = NReservedMavenUtilsBoot.resolveLatestMavenId(
                    NBootDependency.RUNTIME_ID, version -> version.value().startsWith(options.apiVersion() + "."),
                    resolveBootRuntimeRepositories(), options);
            options.runtimeId(selected == null ? resolveDefaultRuntimeId(options.apiVersion()) : selected.toString());
        } else if (NBootUtils.isBlank(NBootDependency.of(options.runtimeId()).version())) {
            options.runtimeId(resolveDefaultRuntimeId(options.apiVersion()));
        }
        if (options.runtimeBootDescriptor() == null) {
            NBootDependency runtime = NBootDependency.of(options.runtimeId());
            Set<NBootDependency> dependencies = NReservedMavenUtilsBoot.loadDependenciesFromId(runtime, resolveBootRuntimeRepositories());
            if (dependencies == null) {
                throw new NBootException(NBootMsg.ofC("unable to load dependencies for %s", runtime));
            }
            options.runtimeBootDescriptor(new NBootDescriptor().id(runtime)
                    .dependencies(dependencies.stream().map(NBootDependency::toDependency).collect(Collectors.toList())));
        }
    }

    private boolean useWorkspaceRuntimeRecord() {
        usingWorkspaceRuntimeRecord = false;
        if (repairingWorkspaceRuntime || options.workspace() == null
                || options.expireTime() != null || options.runtimeBootDescriptor() != null
                || checkRequirements(true) != 0 || isRuntimeLoaded()) {
            return false;
        }
        try {
            usingWorkspaceRuntimeRecord = NBootRuntimeRecord.load(Paths.get(options.workspace()), NUTS_BOOT_VERSION, options);
            if (usingWorkspaceRuntimeRecord) {
                NBootContext.log().log(Level.CONFIG, NBootLog.INTENT_READ, NBootMsg.ofPlain("using workspace runtime record"));
            }
            return usingWorkspaceRuntimeRecord;
        } catch (IOException | RuntimeException ex) {
            NBootContext.log().log(Level.FINE, NBootLog.INTENT_READ, NBootMsg.ofC("unable to read workspace runtime record : %s", ex));
            return false;
        }
    }

    /**
     * return type is Object to remove static dependency on NWorkspace class
     * so than versions of API can evolve independently of Boot
     *
     * @return NWorkspace instance as object
     */
    @Override
    public synchronized NWorkspaceBase workspace() {
        return bContext.callWith(() -> {
            if (loadedWorkspace != null) {
                return loadedWorkspace;
            }
            if (exceptionRunnable != null) {
                exceptionRunnable.run();
                return loadedWorkspace;
            }
            NWorkspaceBaseAndError firstAttempt = doNormalBootstrap();
            if (firstAttempt.retryWorkspaceRuntime) {
                NBootContext.log().log(Level.WARNING, NBootLog.INTENT_NOTICE, NBootMsg.ofPlain("repairing workspace runtime artifacts"));
                usingWorkspaceRuntimeRecord = false;
                repairingWorkspaceRuntime = true;
                preparedWorkspace = false;
                options.runtimeBootDescriptor(null);
                options.runtimeBootArtifacts(Collections.emptyList());
                firstAttempt = doNormalBootstrap();
            }
            final NWorkspaceBaseAndError initialResult = firstAttempt;
            NWorkspaceBaseAndError e = firstAttempt;
            if (e.workspace == null) {
                if (complete != null) {
                    return null;
                }
                boolean restAsked = bnn(options.reset(), false) || bnn(options.recover(), false) || bnn(options.resetHard(), false) || options.expireTime() != null;
                boolean shouldDoMyBest = (e.hasErrorMessages() || e.error != null) && e.incompatibleClassChange && !restAsked && !repairingWorkspaceRuntime;
                if (e.error != null) {
                    if (!shouldDoMyBest) {
                        this.exceptionRunnable = () -> {
                            logError(initialResult.classworld, initialResult.errorList, options);
                            throw initialResult.error;
                        };
                        this.exceptionRunnable.run();
                    } else {
                        logError(firstAttempt.classworld, firstAttempt.errorList, options);
                    }
                }
                if (shouldDoMyBest) {
                    NBootLog log = NBootContext.log();
                    log.error(NBootMsg.ofPlain(NBootI18n.of("incompatible classes detected, force reload binaries...")));
                    preparedWorkspace = false;
                    usingWorkspaceRuntimeRecord = false;
                    options.runtimeBootDescriptor(null);
                    options.runtimeBootArtifacts(Collections.emptyList());
                    options.expireTime(Instant.now()); // force expire all cache
                    NWorkspaceBaseAndError e2 = doNormalBootstrap();
                    if (e2.error != null) {
                        this.exceptionRunnable = () -> {
                            logError(e2.classworld, e2.errorList, options);
                            throw e2.error;
                        };
                        this.exceptionRunnable.run();
                    }
                    e = e2;
                }
            }
            return loadedWorkspace = e.workspace;
        });
    }

    private boolean bnn(Boolean b, boolean d) {
        if (b == null) {
            return d;
        }
        return b;
    }

    private static class NWorkspaceBaseAndError {
        public NBootWorkspaceFactory factory;
        public URL[] classworld;
        NWorkspaceBase workspace;
        NBootException error;
        NBootErrorInfoList errorList;
        boolean incompatibleClassChange;
        boolean retryWorkspaceRuntime;

        public NWorkspaceBaseAndError withError(NBootException error) {
            this.error = error;
            return this;
        }

        public boolean hasErrorMessages() {
            return (errorList != null && !errorList.list().isEmpty());
        }
//        public NWorkspaceBaseAndError(NWorkspaceBase workspace, Runnable exceptionRunnable,NBootErrorInfoList errorList,Throwable... errors) {
//            this.workspace = workspace;
//            this.errorList = errorList;
//            this.exceptionRunnable = exceptionRunnable;
//            this.errors = new ArrayList<>(Arrays.asList(errors));
//        }
    }

    private NWorkspaceBaseAndError doNormalBootstrap() {
        NWorkspaceBaseAndError result = new NWorkspaceBaseAndError();
        NBootErrorInfoList errorList = new NBootErrorInfoList();
        result.errorList = errorList;
        prepareWorkspace();
        if (hasUnsatisfiedRequirements()) {
            result.withError(new NBootUnsatisfiedRequirementsException(NBootMsg.ofC(NBootI18n.of("unable to open a distinct version : %s from nuts#%s"), getRequirementsHelpString(true), NBootWorkspaceImpl.NUTS_BOOT_VERSION)));
            return result;
        }
        NBootLog log = NBootContext.log();
        NWorkspaceBase wsInstance = null;
        URLClassLoader workspaceClassLoader = null;
        Path repairFolder = null;
        Path scratchFolder = null;
        boolean providerReady = false;
        try {
            boolean reset = Boolean.TRUE.equals(options.reset()) || Boolean.TRUE.equals(options.resetHard());
            if (NBootUtils.isBlank(options.apiVersion())
                    || NBootUtils.isBlank(options.runtimeId())
                    || (!isRuntimeLoaded() && options.runtimeBootDescriptor() == null)
            ) {
                return result.withError(new NBootException(NBootMsg.ofPlain(NBootI18n.of("invalid workspace state"))));
            }

            ClassLoader parent = getContextClassLoader();
            List<NBootArtifact> artifacts = Collections.emptyList();
            URL[] loaderURLs = new URL[0];
            URL[] bootClassWorldURLs = loaderURLs;
            if (!isRuntimeLoaded()) {
                if (usingWorkspaceRuntimeRecord) {
                    artifacts = options.runtimeBootArtifacts();
                    NBootRuntimeRecord.checkArtifacts(artifacts);
                    if (reset) {
                        scratchFolder = Files.createTempDirectory("nuts-runtime-");
                        artifacts = NBootRuntimeRecord.copyArtifacts(artifacts, scratchFolder);
                    }
                } else {
                    if ((repairingWorkspaceRuntime || Boolean.TRUE.equals(options.recover()) || options.expireTime() != null)
                            && options.workspace() != null) {
                        NBootRuntimeRecord.deleteCachedArtifacts(Paths.get(options.workspace()));
                    }
                    Path artifactFolder;
                    if (reset || options.workspace() == null) {
                        scratchFolder = Files.createTempDirectory("nuts-runtime-");
                        artifactFolder = scratchFolder;
                    } else if (repairingWorkspaceRuntime || Boolean.TRUE.equals(options.recover())) {
                        repairFolder = Files.createTempDirectory(Files.createDirectories(Paths.get(options.workspace())), ".nuts-runtime-");
                        artifactFolder = repairFolder;
                    } else {
                        artifactFolder = NBootWorkspaceLocator.artifactDirectory(Paths.get(options.workspace()));
                    }
                    String workspaceBootLibFolder = artifactFolder.toString();
                    NBootRepositoryLocation[] repositories = options.bootRepositories() == null ? new NBootRepositoryLocation[0] : options.bootRepositories().stream().flatMap(x -> NBootUtils.split(x, "\n;", true, true).stream().map(NBootRepositoryLocation::of)).toArray(NBootRepositoryLocation[]::new);
                    NBootRepositoryLocation workspaceBootLibFolderRepo = NBootRepositoryLocation.of("nuts@" + workspaceBootLibFolder);
                    artifacts = resolveBootArtifacts(options.runtimeBootDescriptor(), repositories, workspaceBootLibFolderRepo, false, errorList, parent);
                }
                Set<String> seenIds = new HashSet<>();
                Set<URL> loaderPaths = new LinkedHashSet<>();
                Set<URL> reportedPaths = new LinkedHashSet<>();
                for (NBootArtifact artifact : artifacts) {
                    if (seenIds.add(NBootDependency.of(artifact.id()).shortName())) {
                        URL url = artifact.url();
                        loaderPaths.add(url);
                        if (artifact.isIncludedInClasspath()) {
                            log.with().level(Level.WARNING).verbCache().log(NBootMsg.ofC("url will not be loaded (already in classloader) : %s", url));
                        } else {
                            reportedPaths.add(url);
                        }
                    }
                }
                loaderURLs = loaderPaths.toArray(new URL[0]);
                bootClassWorldURLs = reportedPaths.toArray(new URL[0]);
            }
            options.runtimeBootArtifacts(artifacts);
            result.classworld = bootClassWorldURLs;
            workspaceClassLoader = new URLClassLoader(loaderURLs, parent);
            options.classWorldLoader(workspaceClassLoader);
            if (log.isLoggable(Level.CONFIG)) {
                if (bootClassWorldURLs.length == 0) {
                    log.log(Level.CONFIG, NBootLog.INTENT_SUCCESS, NBootMsg.ofPlain(NBootI18n.of("empty nuts class world. All dependencies are already loaded in classpath, most likely")));
                } else if (bootClassWorldURLs.length == 1) {
                    log.log(Level.CONFIG, NBootLog.INTENT_SUCCESS, NBootMsg.ofC(NBootI18n.of("resolve nuts class world to : %s %s"), NBootUtils.getURLDigest(bootClassWorldURLs[0]), bootClassWorldURLs[0]));
                } else {
                    log.log(Level.CONFIG, NBootLog.INTENT_SUCCESS, NBootMsg.ofPlain(NBootI18n.of("resolve nuts class world to : ")));
                    for (URL u : bootClassWorldURLs) {
                        log.log(Level.CONFIG, NBootLog.INTENT_SUCCESS, NBootMsg.ofC("    %s : %s", NBootUtils.getURLDigest(u), u));
                    }
                }
            }
            options.classWorldURLs(Arrays.asList(bootClassWorldURLs));
            log.log(Level.CONFIG, NBootLog.INTENT_NOTICE, NBootMsg.ofPlain(NBootI18n.of("search for NutsBootWorkspaceFactory service implementations")));
            ServiceLoader<NBootWorkspaceFactory> serviceLoader = ServiceLoader.load(NBootWorkspaceFactory.class, workspaceClassLoader);
            List<NBootWorkspaceFactory> factories = new ArrayList<>(5);
            for (NBootWorkspaceFactory a : serviceLoader) {
                factories.add(a);
            }
            if (usingWorkspaceRuntimeRecord || repairingWorkspaceRuntime) {
                if (factories.isEmpty()) {
                    throw new NBootException(NBootMsg.ofPlain("no workspace provider in the resolved runtime"));
                }
                Class<?> runtimeClass = Class.forName("net.thevpc.nuts.runtime.standalone.workspace.DefaultNWorkspace", false, workspaceClassLoader);
                String actual = (String) runtimeClass.getField("RUNTIME_VERSION").get(null);
                if (!actual.equals(NBootDependency.of(options.runtimeId()).version())) {
                    throw new NBootException(NBootMsg.ofC("requested runtime %s but found version %s", options.runtimeId(), actual));
                }
            }
            factories.sort(new NBootWorkspaceFactoryComparator(options));
            if (log.isLoggable(Level.CONFIG)) {
                switch (factories.size()) {
                    case 0: {
                        log.log(Level.CONFIG, NBootLog.INTENT_SUCCESS, NBootMsg.ofPlain(NBootI18n.of("unable to detect NutsBootWorkspaceFactory service implementations")));
                        break;
                    }
                    case 1: {
                        log.log(Level.CONFIG, NBootLog.INTENT_SUCCESS, NBootMsg.ofC(NBootI18n.of("detect NutsBootWorkspaceFactory service implementation : %s"), factories.get(0).getClass().getName()));
                        break;
                    }
                    default: {
                        log.log(Level.CONFIG, NBootLog.INTENT_SUCCESS, NBootMsg.ofPlain(NBootI18n.of("detect NutsBootWorkspaceFactory service implementations are :")));
                        for (NBootWorkspaceFactory u : factories) {
                            log.log(Level.CONFIG, NBootLog.INTENT_SUCCESS, NBootMsg.ofC("    %s", u.getClass().getName()));
                        }
                    }
                }
            }
            NBootWorkspaceFactory factoryInstance;
            List<String> exceptions = new ArrayList<>();
            for (NBootWorkspaceFactory a : factories) {
                factoryInstance = a;
                try {
                    providerReady = true;
                    if (log.isLoggable(Level.CONFIG)) {
                        log.log(Level.CONFIG, NBootLog.INTENT_NOTICE, NBootMsg.ofC(NBootI18n.of("create workspace using %s"), factoryInstance.getClass().getName()));
                    }
                    result.factory = factoryInstance;
                    options.bootWorkspaceFactory(factoryInstance);
                    wsInstance = a.createWorkspace(options);
                } catch (NBootWorkspaceAlreadyExistsException ex) {
                    log.error(NBootMsg.ofPlain(ex.getMessage()), ex);
                    return result.withError(ex);
                } catch (NBootWorkspaceNotFoundException ex) {
                    String m = options.openMode();
                    if (NBootUtils.sameEnum(m, "OPEN_OR_NULL")) {
                        //just ignore
                    } else {
                        log.error(NBootMsg.ofPlain(ex.getMessage()), ex);
                        return result.withError(ex);
                    }
                    return result;
                } catch (NBootException ex) {
                    if (ex.exitCode() == 0) {
                        return result;
                    }
                    return result.withError(ex);
                } catch (UnsatisfiedLinkError | Exception ex) {
                    exceptions.add(NBootUtils.stacktrace(ex));
                    log.error(NBootMsg.ofC(NBootI18n.of("unable to create workspace using factory %s"), a), ex);
                    if (usingWorkspaceRuntimeRecord && !repairingWorkspaceRuntime) {
                        // The cached workspace runtime record may point to an
                        // outdated runtime JAR (common while developing).
                        // Retry once with a freshly resolved runtime instead of
                        // failing the whole bootstrap.
                        result.retryWorkspaceRuntime = true;
                        if (workspaceClassLoader != null) {
                            try {
                                workspaceClassLoader.close();
                            } catch (IOException closeError) {
                                ex.addSuppressed(closeError);
                            }
                        }
                        return result;
                    }
                    // if the creation generates an error
                    // just stop
                    break;
                }
                if (wsInstance != null) {
                    break;
                }
            }
            if (wsInstance == null) {
                //should never happen
                log.error(NBootMsg.ofC(NBootI18n.of("unable to load Workspace \"%s\" from ClassPath :"), options.name()));
                for (URL url : bootClassWorldURLs) {
                    log.error(NBootMsg.ofC("\t %s", NBootUtils.formatURL(url)));
                }
                if (exceptions.isEmpty()) {
                    log.error(NBootMsg.ofC(NBootI18n.of("current classpath does not any Nuts Workspace implementation at %s"), options.workspace()));
                }
                for (String exception : exceptions) {
                    log.error(NBootMsg.ofC("%s", exception));
                }
                log.error(NBootMsg.ofC(NBootI18n.of("unable to load Workspace Component from ClassPath : %s"), Arrays.asList(bootClassWorldURLs)));
                result.withError(new NBootInvalidWorkspaceException(this.options.workspace(), NBootMsg.ofC(NBootI18n.of("unable to load Workspace Component from ClassPath : %s%n  caused by:%n\t%s"), Arrays.asList(bootClassWorldURLs), exceptions.stream().map(Object::toString).collect(Collectors.joining("\n\t")))));
            } else {
                result.workspace = wsInstance;
            }
        } catch (Throwable ex) {
            if (usingWorkspaceRuntimeRecord && !providerReady
                    && (ex instanceof LinkageError || ex instanceof ServiceConfigurationError || ex instanceof Exception)) {
                result.retryWorkspaceRuntime = true;
                if (workspaceClassLoader != null) {
                    try {
                        workspaceClassLoader.close();
                    } catch (IOException closeError) {
                        ex.addSuppressed(closeError);
                    }
                }
            }
            NBootMsg message;
            if (ex instanceof IncompatibleClassChangeError) {
                result.incompatibleClassChange = true;
                message = NBootMsg.ofC(NBootI18n.of("unable to boot nuts workspace because the installed binaries are incompatible with the current nuts bootstrap version %s\nusing '-N' command line flag should fix the problem"), NBootWorkspaceImpl.NUTS_BOOT_VERSION);
                errorList.addFirst(
                        new NBootMsg[]{
                                NBootMsg.ofC(NBootI18n.of("unable to boot nuts workspace because the installed binaries are incompatible with the current nuts bootstrap version %s"), NBootWorkspaceImpl.NUTS_BOOT_VERSION),
                                NBootMsg.ofC(NBootI18n.of("using '-N' command line flag should fix the problem"), NBootWorkspaceImpl.NUTS_BOOT_VERSION)
                        },
                        ex
                );
            } else if (ex instanceof UnsatisfiedLinkError) {
                message = NBootMsg.ofC(NBootI18n.of("unable to boot nuts workspace because the installed binaries are incompatible with the current nuts bootstrap version %s\nusing '-N' command line flag should fix the problem"), NBootWorkspaceImpl.NUTS_BOOT_VERSION);
                errorList.addFirst(message, ex);
            } else if (ex instanceof NBootException) {
                message = NBootMsg.ofPlain(NBootI18n.of("unable to bootstrap nuts workspace"));
                errorList.addFirst(message, ex);
            } else {
                message = NBootMsg.ofC(NBootI18n.of("unable to bootstrap nuts workspace : %s"), ex.getMessage());
                errorList.addFirst(message, ex);
            }
            if (ex instanceof NBootException) {
                result.withError((NBootException) ex);
            } else {
                result.withError(new NBootException(message, ex));
            }
        } finally {
            if (repairFolder != null && result.workspace == null) {
                discardFailedRuntimeRepair(repairFolder, workspaceClassLoader);
            }
            if (scratchFolder != null) {
                if (result.workspace == null) {
                    discardFailedRuntimeRepair(scratchFolder, workspaceClassLoader);
                } else {
                    try (Stream<Path> paths = Files.walk(scratchFolder)) {
                        paths.sorted().forEach(path -> path.toFile().deleteOnExit());
                    } catch (IOException ex) {
                        log.log(Level.FINE, NBootLog.INTENT_NOTICE, NBootMsg.ofC("unable to schedule runtime scratch cleanup : %s", ex));
                    }
                }
            }
        }
        return result;
    }

    private void discardFailedRuntimeRepair(Path folder, URLClassLoader loader) {
        try {
            if (loader != null) {
                loader.close();
            }
            try (Stream<Path> files = Files.walk(folder)) {
                for (Iterator<Path> paths = files.sorted(Comparator.reverseOrder()).iterator(); paths.hasNext(); ) {
                    Files.deleteIfExists(paths.next());
                }
            }
        } catch (IOException | UncheckedIOException ex) {
            NBootContext.log().log(Level.FINE, NBootLog.INTENT_NOTICE, NBootMsg.ofC("unable to discard incomplete runtime repair : %s", ex));
        }
    }


    private ClassLoader getContextClassLoader() {
        Supplier<ClassLoader> classLoaderSupplier = options.classLoaderSupplier();
        if (classLoaderSupplier != null) {
            ClassLoader classLoader = classLoaderSupplier.get();
            if (classLoader != null) {
                return classLoader;
            }
        }
        return Thread.currentThread().getContextClassLoader();
    }

    public NBootWorkspace runWorkspace() {
        return bContext.callWith(() -> {
            try {
                NBootCompleteCmdlineRequest cmdComplete = null;
                if (complete != null) {
                    List<String> optArgs = (unparsedOptions == null || unparsedOptions.optionArgs() == null) ? Collections.emptyList() : Arrays.asList(unparsedOptions.optionArgs());
                    NBootCompleteRequestOrResult r = NBootWorkspaceCmdLineParser.complete(new NBootCompleteCmdlineRequest(complete, optArgs));
                    if (r instanceof NBootCompleteResult) {
                        NBootContext.context().log.out().println(((NBootCompleteResult) r).format());
                        return this;
                    } else {
                        cmdComplete = (NBootCompleteCmdlineRequest) r;
                    }
                }
                if (NBootUtils.firstNonNull(options.commandHelp(), false)) {
                    NBootWorkspaceHelper.runCommandHelp(options, cmdComplete);
                } else if (NBootUtils.firstNonNull(options.commandVersion(), false)) {
                    NBootWorkspaceHelper.runCommandVersion(() -> getApiDigestOrInternal(), options, cmdComplete);
                } else {
                    if (hasUnsatisfiedRequirements()) {
                        runNewProcess(cmdComplete);
                        return this;
                    }
                    NWorkspaceBase ws = this.workspace();
                    if (ws != null) {
                        if (cmdComplete != null) {
                            ws.completeBootCommand(cmdComplete);
                        } else {
                            ws.runBootCommand();
                        }
                    }
                }
            } catch (Exception ex) {
                throw doLogException(ex);
            }
            return this;
        });
    }

    private RuntimeException doLogException(Exception ex) {
        return bContext.callWith(() -> {
            NExceptionWithExitCodeBase ec = NBootUtils.findThrowable(ex, NExceptionWithExitCodeBase.class, null);
            int c = ec == null ? 254 : ec.exitCode();
            if (c != 0) {
                NAnyBootAwareExceptionBase u = NBootUtils.findThrowable(ex, NAnyBootAwareExceptionBase.class, null);
                if (u != null) {
                    try {
                        u.processThrowable(options);
                    } catch (Exception any) {
                        NBootUtils.processThrowable(ex, true, NBootUtils.resolveShowStackTrace(options), NBootUtils.resolveGui(options));
                    }
                } else {
                    NBootUtils.processThrowable(ex, true, NBootUtils.resolveShowStackTrace(options), NBootUtils.resolveGui(options));
                }
            }
            if (ec instanceof RuntimeException) {
                return (RuntimeException) ec;
            }
            return new NBootException(NBootMsg.ofPlain(ex.getMessage()==null?"Error":ex.getMessage()), ex);
        });
    }


    private void fallbackInstallActionUnavailable(String message) {
        NBootContext.log().error(NBootMsg.ofPlain(message));
    }

    private void logError(URL[] bootClassWorldURLs, NBootErrorInfoList ths, NBootOptionsInfo options0) {
        if (ths.list().isEmpty()) {
            return;
        }
        bContext.runWith(() -> {
            NBootOptionsInfo options = options0;
            if (options == null) {
                options = this.options;
            }
            if (options == null) {
                options = new NBootOptionsInfo();
            }
            boolean showStackTrace = NBootUtils.resolveShowStackTrace(options);
            boolean showGui = NBootUtils.resolveGui(options);

            String workspace = options.workspace();
            Map<String, String> rbc_locations = options.storeLocations();
            if (rbc_locations == null) {
                rbc_locations = new HashMap<>();
            }
            String apiDigestOrInternal = getApiDigestOrInternal();
            if ("<internal>".equals(apiDigestOrInternal)) {
                apiDigestOrInternal = null;
            }
            NBootLog log = NBootContext.log();
            log.setOptions(options);
            if (!showStackTrace) {
                log.error(NBootMsg.ofC(NBootI18n.of("unable to bootstrap nuts %s %s"), NUTS_BOOT_VERSION, NBootUtils.isBlank(apiDigestOrInternal) ? "" : ("(digest " + apiDigestOrInternal + ")")));
                for (NReservedErrorInfo e : ths.list()) {
                    log.error(NBootMsg.ofC("%s", e.toString()));
                }
                return;
            }
            log.error(NBootMsg.ofC("unable to bootstrap nuts %s %s", NUTS_BOOT_VERSION, NBootUtils.isBlank(apiDigestOrInternal) ? "" : ("(digest " + apiDigestOrInternal + ")")));
            if (!ths.list().isEmpty()) {
                log.error(NBootMsg.ofC("%s", ths.list().get(0)));
            }
            log.error(NBootMsg.ofPlain(NBootI18n.of("here after current environment info:")));
            log.error(NBootMsg.ofC("  nuts-boot-version                : %s", NUTS_BOOT_VERSION));
            log.error(NBootMsg.ofC("  nuts-boot-api-version            : %s", NBootUtils.desc(options.apiVersion())));
            log.error(NBootMsg.ofC("  nuts-boot-runtime                : %s", NBootUtils.desc(options.runtimeId())));
            log.error(NBootMsg.ofC("  nuts-boot-repositories           : %s", NBootUtils.desc(options.bootRepositories())));
            log.error(NBootMsg.ofC("  workspace-location               : %s", NBootUtils.firstNonNull(workspace, "<default-location>")));
            log.error(NBootMsg.ofC("  nuts-boot-args                   : %s", asCmdLine(options, null)));
            log.error(NBootMsg.ofC("  nuts-app-args                    : %s", NBootUtils.nonNullStrList(options.applicationArguments())));
            log.error(NBootMsg.ofC("  option-read-only                 : %s", NBootUtils.firstNonNull(options.readOnly(), false)));
            log.error(NBootMsg.ofC("  option-trace                     : %s", NBootUtils.firstNonNull(options.trace(), false)));
            log.error(NBootMsg.ofC("  option-progress                  : %s", NBootUtils.desc(options.progressOptions())));
            log.error(NBootMsg.ofC("  option-open-mode                 : %s", NBootUtils.desc(NBootUtils.firstNonNull(options.openMode(), "OPEN_OR_CREATE"))));

            List<NBootArtifact> bootArtifacts = options.runtimeBootArtifacts();
            URL runtimeUrl = bootArtifacts.isEmpty() ? null : bootArtifacts.get(0).url();
            String rtHash = runtimeUrl == null ? "" : NBootUtils.getURLDigest(runtimeUrl);
            log.error(NBootMsg.ofC("  nuts-runtime-digest              : %s", NBootUtils.desc(rtHash)));

            if (bootClassWorldURLs == null || bootClassWorldURLs.length == 0) {
                log.error(NBootMsg.ofC("  nuts-runtime-classpath           : %s", "<undefined>"));
            } else {
                log.error(NBootMsg.ofC("  nuts-runtime-hash                : %s", "<undefined>"));
                for (int i = 0; i < bootClassWorldURLs.length; i++) {
                    URL bootClassWorldURL = bootClassWorldURLs[i];
                    if (i == 0) {
                        log.error(NBootMsg.ofC("  nuts-runtime-classpath           : %s", NBootUtils.formatURL(bootClassWorldURL)));
                    } else {
                        log.error(NBootMsg.ofC("                                     %s", NBootUtils.formatURL(bootClassWorldURL)));
                    }
                }
            }
            log.error(NBootMsg.ofC("  java-version                     : %s", System.getProperty("java.version")));
            log.error(NBootMsg.ofC("  java-executable                  : %s", NBootUtils.desc(NBootUtils.resolveJavaCommand(null))));
            log.error(NBootMsg.ofC("  java-class-path                  : %s", System.getProperty("java.class.path")));
            log.error(NBootMsg.ofC("  java-library-path                : %s", System.getProperty("java.library.path")));
            log.error(NBootMsg.ofC("  os-name                          : %s", System.getProperty("os.name")));
            log.error(NBootMsg.ofC("  os-arch                          : %s", System.getProperty("os.arch")));
            log.error(NBootMsg.ofC("  os-version                       : %s", System.getProperty("os.version")));
            log.error(NBootMsg.ofC("  user-name                        : %s", System.getProperty("user.name")));
            log.error(NBootMsg.ofC("  user-home                        : %s", System.getProperty("user.home")));
            log.error(NBootMsg.ofC("  user-dir                         : %s", System.getProperty("user.dir")));
            log.error(NBootMsg.ofPlain(""));
            NBootLogConfig logConfig = options.logConfig();
            if (logConfig == null || logConfig.logTermLevel() == null || (logConfig.logFileLevel() != null && logConfig.logFileLevel().intValue() > Level.FINEST.intValue())) {
                log.error(NBootMsg.ofPlain(NBootI18n.of("If the problem persists you may want to get more debug info by adding '--verbose' arguments.")));
            }
            if (!NBootUtils.firstNonNull(options.reset(), false) && !NBootUtils.firstNonNull(options.recover(), false) && options.expireTime() == null) {
                log.error(NBootMsg.ofPlain(NBootI18n.of("You may also enable recover mode to ignore existing cache info with '--recover' and '--expire' arguments.")));
                log.error(NBootMsg.ofPlain(NBootI18n.of("Here is the proper command : ")));
                log.error(NBootMsg.ofPlain("  java -jar nuts.jar --verbose --recover --expire [...]"));
            } else if (!NBootUtils.firstNonNull(options.reset(), false) && NBootUtils.firstNonNull(options.recover(), false) && options.expireTime() == null) {
                log.error(NBootMsg.ofPlain(NBootI18n.of("You may also enable full reset mode to ignore existing configuration with '--reset' argument.")));
                log.error(NBootMsg.ofPlain(NBootI18n.of("ATTENTION: this will delete all your nuts configuration. Use it at your own risk.")));
                log.error(NBootMsg.ofPlain(NBootI18n.of("Here is the proper command : ")));
                log.error(NBootMsg.ofPlain("  java -jar nuts.jar --verbose --reset [...]"));
            }
            if (!ths.list().isEmpty()) {
                log.error(NBootMsg.ofPlain(NBootI18n.of("error stack trace is:")));
                for (NReservedErrorInfo th : ths.list()) {
                    StringBuilder msg = new StringBuilder();
                    List<Object> msgParams = new ArrayList<>();
                    msg.append("[error]");
                    if (th.getNutsId() != null) {
                        msg.append(" <id>=%s");
                        msgParams.add(th.getNutsId());
                    }
                    if (th.getRepository() != null) {
                        msg.append(" <repo>=%s");
                        msgParams.add(th.getRepository());
                    }
                    if (th.getUrl() != null) {
                        msg.append(" <url>=%s");
                        msgParams.add(th.getUrl());
                    }
                    if (th.getThrowable() != null) {
                        msg.append(" <error>=%s");
                        msgParams.add(th.getThrowable().toString());
                    } else {
                        msg.append(" <error>=%s");
                        msgParams.add(NBootI18n.of("unexpected error"));
                    }
                    log.error(NBootMsg.ofC(msg.toString(), msgParams.toArray()));
                    log.error(NBootMsg.ofPlain(th.toString()), th.getThrowable());
                }
            } else {
                log.error(NBootMsg.ofPlain(NBootI18n.of("no stack trace is available.")));
            }
            log.error(NBootMsg.ofPlain(NBootI18n.of("now exiting nuts, Bye!")));
        });
    }

    /**
     * build and return unsatisfied requirements
     *
     * @param unsatisfiedOnly when true return requirements for new instance
     * @return unsatisfied requirements
     */
    private int checkRequirements(boolean unsatisfiedOnly) {
        int req = 0;
        if (!NBootUtils.isBlank(options.apiVersion())) {
            if (!unsatisfiedOnly || !options.apiVersion().equals(NBootWorkspaceImpl.NUTS_BOOT_VERSION)) {
                req += 1;
            }
        }
        if (!NBootUtils.isBlank(options.javaCommand())) {
            if (!unsatisfiedOnly || !NBootUtils.isActualJavaCommand(options.javaCommand())) {
                req += 2;
            }
        }
        if (!NBootUtils.isBlank(options.javaOptions())) {
            if (!unsatisfiedOnly || !NBootUtils.isActualJavaOptions(options.javaOptions())) {
                req += 4;
            }
        }
        return req;
    }

    /**
     * return a string representing unsatisfied constraints
     *
     * @param unsatisfiedOnly when true return requirements for new instance
     * @return a string representing unsatisfied constraints
     */
    public String getRequirementsHelpString(boolean unsatisfiedOnly) {
        int req = unsatisfiedOnly ? newInstanceRequirements : checkRequirements(false);
        StringBuilder sb = new StringBuilder();
        if ((req & 1) != 0) {
            sb.append("nuts version ").append(NBootDependency.ofApi(options.apiVersion()));
        }
        if ((req & 2) != 0) {
            if (sb.length() > 0) {
                sb.append(" and ");
            }
            sb.append("java command ").append(options.javaCommand());
        }
        if ((req & 4) != 0) {
            if (sb.length() > 0) {
                sb.append(" and ");
            }
            sb.append("java options ").append(options.javaOptions());
        }
        if (sb.length() > 0) {
            sb.insert(0, "required ");
            return sb.toString();
        }
        return null;
    }

    private List<NBootArtifact> resolveBootArtifacts(NBootDescriptor descr, NBootRepositoryLocation[] repositories, NBootRepositoryLocation workspaceBootLibFolder, boolean recover, NBootErrorInfoList errorList, ClassLoader parent) throws MalformedURLException {
        return bContext.callWith(() -> {
            NBootDependency id = descr.id();
            List<NBootDependency> deps = descr.dependencies();
            List<NBootArtifact> artifacts = new ArrayList<>(deps.size() + 1);
            String name = "runtime";
            File file = NReservedMavenUtilsBoot.getBootCacheJar(NBootDependency.of(options.runtimeId()), repositories, workspaceBootLibFolder, !recover, name, options.expireTime(), errorList, options, pathExpansionConverter);
            URL runtimeUrl = file.toURI().toURL();
            artifacts.add(new NBootArtifact(id.toString(), runtimeUrl, NBootUtils.isLoadedClassPath(runtimeUrl, parent)));

            NBootLog log = NBootContext.log();
            if (log.isLoggable(Level.CONFIG)) {
                String rtHash = "";
                if (options.runtimeId() != null) {
                    rtHash = NBootUtils.getFileOrDirectoryDigest(file.toPath());
                    if (rtHash == null) {
                        rtHash = "";
                    }
                }
                log.log(Level.CONFIG, NBootLog.INTENT_NOTICE, NBootMsg.ofC(NBootI18n.of("detect %s version %s - digest %s from %s"), name, id.toString(), rtHash, file));
            }

            for (NBootDependency s : deps) {
                if (NBootUtils.isAcceptDependency(s, options)) {
                    URL url = NReservedMavenUtilsBoot.getBootCacheJar(s, repositories, workspaceBootLibFolder, !recover, name + " dependency", options.expireTime(), errorList, options, pathExpansionConverter).toURI().toURL();
                    artifacts.add(new NBootArtifact(s.toString(), url, NBootUtils.isLoadedClassPath(url, parent)));
                }
            }
            return artifacts;
        });
    }

    private String resolveDefaultRuntimeId(String sApiVersion) {
        // check fo qualifier
        int q = sApiVersion.indexOf('-');
        if (q > 0) {
            return NBootDependency.ofRuntime((sApiVersion.substring(0, q) + ".0" + sApiVersion.substring(q))).toString();
        }
        return NBootDependency.ofRuntime(sApiVersion + ".0").toString();
    }

}
