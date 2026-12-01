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
package net.thevpc.nuts.runtime.standalone.executor.java;

import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.cmdline.NArg;
import net.thevpc.nuts.cmdline.NCmdLine;

import net.thevpc.nuts.command.NExecutionContext;
import net.thevpc.nuts.command.NExecutionException;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.core.*;
import net.thevpc.nuts.io.NOut;
import net.thevpc.nuts.reflect.NClassLoader;
import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScorableContext;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.text.*;
import net.thevpc.nuts.core.NWorkspaceCmdLineParser;

import net.thevpc.nuts.core.NIsolationLevel;
import net.thevpc.nuts.platform.NShellFamily;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.io.NPrintStream;
import net.thevpc.nuts.io.NTerminalMode;
import net.thevpc.nuts.runtime.standalone.executor.AbstractSyncIProcessExecHelper;
import net.thevpc.nuts.runtime.standalone.executor.NExecutionContextUtils;
import net.thevpc.nuts.runtime.standalone.executor.embedded.ClassloaderAwareRunnableImpl;
import net.thevpc.nuts.runtime.standalone.io.net.util.NetUtils;
import net.thevpc.nuts.runtime.standalone.util.CoreNUtils;
import net.thevpc.nuts.runtime.standalone.io.util.IProcessExecHelper;
import net.thevpc.nuts.runtime.standalone.util.NDebugString;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.DefaultNExecutionContext;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.recom.NRecommendationPhase;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.recom.RequestQueryInfo;
import net.thevpc.nuts.spi.NComponentScope;
import net.thevpc.nuts.spi.NScopeType;
import net.thevpc.nuts.spi.NExecutorComponent;
import net.thevpc.nuts.log.NLogConfig;
import net.thevpc.nuts.util.*;

import net.thevpc.nuts.command.NExecutionType;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.net.MalformedURLException;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Created by vpc on 1/7/17.
 */
@NComponentScope(NScopeType.WORKSPACE)
public class JavaExecutorComponent implements NExecutorComponent {

    // PERF-12: compile once instead of once per classpath entry
    private static final Pattern NUTS_JAR_PATTERN = Pattern.compile(".*[/\\\\]nuts-(?<v>[0-9.]+)[.]jar");

    public static NId ID;

    @Override
    public NId id() {
        return ID;
    }

    @Override
    public int exec(NExecutionContext executionContext) {
        return execHelper(executionContext).exec();
    }


    @NScore
    public static int getScore(NScorableContext ctx) {
        if (ID == null) {
            ID = NId.get("net.thevpc.nuts.exec:java").get();
        }
        NDefinition def = ctx.criteria(NDefinition.class);
        if (def != null) {
            String shortName = def.id().shortName();
            //for executors
            if ("net.thevpc.nuts.exec:exec-java".equals(shortName)) {
                return NScorable.DEFAULT_SCORE + 10;
            }
            if ("java".equals(shortName)) {
                return NScorable.DEFAULT_SCORE + 10;
            }
            if ("jar".equals(def.descriptor().packaging())) {
                return NScorable.DEFAULT_SCORE + 10;
            }
        }
        return NScorable.UNSUPPORTED_SCORE;
    }

    public static NWorkspaceOptionsBuilder createChildOptions(NExecutionContext executionContext) {
        NSession session = executionContext.session();
        NWorkspaceOptionsBuilder options = NWorkspace.of().bootOptions().toWorkspaceOptions().builder();
        options.dry(executionContext.isDry());
        options.bot(executionContext.isBot());

        //copy session parameters to the newly created workspace
        options.showStacktrace(session.showStacktrace().orDefault());
        options.gui(session.isGui());
        options.outLinePrefix(session.outLinePrefix());
        options.errLinePrefix(session.errLinePrefix());
        options.debug(session.debug().orDefault());
        options.trace(session.isTrace());
        options.previewRepo(session.isPreviewRepo());
        options.cached(session.isCached());
        options.indexed(session.isIndexed());
        options.confirm(session.confirm().orDefault());
        options.force(session.isForce());
        options.transitive(session.isTransitive());
        options.outputFormat(session.outputFormat().orDefault());
        switch (options.terminalMode().orElse(NTerminalMode.DEFAULT)) {
            //retain filtered
            case DEFAULT:
                options.terminalMode(session.terminal().out().terminalMode());
                //retain filtered
            case FILTERED:
                break;
            //retain inherited
            case INHERITED:
                break;
            default:
                options.terminalMode(session.terminal().out().terminalMode());
                break;
        }
        options.expireTime(session.expireTime().orNull());

        Level logTermLevel = session.logTermLevel();
        Level logFileLevel = session.logFileLevel();
        if (logTermLevel != null || logFileLevel != null) {
            NLogConfig lc = options.logConfig().orNull();
            if (lc == null) {
                lc = new NLogConfig();
            } else {
                lc = lc.copy();
            }
            if (logTermLevel != null) {
                lc.logTermLevel(logTermLevel);
            }
            if (logFileLevel != null) {
                lc.logFileLevel(logFileLevel);
            }
        }
        for (Iterator<String> iterator = executionContext.executorOptions().iterator(); iterator.hasNext(); ) {
            String a = iterator.next();
            if (a.startsWith("-Dnuts.args=")) {
                executionContext.workspaceOptions().add(a.substring("-Dnuts.args=".length()));
                iterator.remove();
            }
        }
        for (String a : executionContext.workspaceOptions()) {
            NWorkspaceOptions extraOptions = NWorkspaceOptionsBuilder.of().setCmdLine(
                    NCmdLine.parseDefault(a).get().toStringArray()
            ).build();
            options.copyFrom(extraOptions, NAssignmentPolicy.SOURCE_NON_NULL);
        }
        //sandbox workspace children are always confined
        if (options.isolationLevel().orNull() == NIsolationLevel.SANDBOX) {
            options.isolationLevel(NIsolationLevel.CONFINED);
        }
        options.unsetCreationOptions().unsetRuntimeOptions();
        return options;
    }

    //@Override
    public IProcessExecHelper execHelper(NExecutionContext executionContext) {
        NDefinition def = executionContext.definition();
        Path contentFile = def.content().flatMap(NPath::toPath).orNull();
        NSession session = executionContext.session();
        boolean installed = !executionContext.isTemporary() && def.installInformation().get().installStatus().isInstalled();
        NSession preparationSession = installed ? session.copy().fetchStrategy(NFetchStrategy.OFFLINE) : session;
        final JavaExecutorOptions joptions = preparationSession.callWith(() -> new JavaExecutorOptions(
                def,
                executionContext.isTemporary(),
                executionContext.arguments(),
                executionContext.executorOptions(),
                NBlankable.isBlank(executionContext.directory()) ?
                        NPath.ofUserDirectory()
                        : executionContext.directory(),
                null, installed, executionContext.executionType() == NExecutionType.EMBEDDED
        ));
        NExecutionType effectiveType = executionContext.executionType();
        boolean autoDetach = false;
        if (executionContext.isDetach() && effectiveType == NExecutionType.EMBEDDED) {
            throw new NExecutionException(NMsg.ofP("detach needs a separate process: it cannot be combined with embedded execution"), NExecutionException.ERROR_1);
        }
        if (effectiveType == NExecutionType.SPAWN && !executionContext.isDetach()) {
            EmbeddedExecPolicy.Mode mode = EmbeddedExecPolicy.consumeAndDecide(executionContext, joptions);
            if (mode == EmbeddedExecPolicy.Mode.EMBEDDED) {
                effectiveType = NExecutionType.EMBEDDED;
            } else if (mode == EmbeddedExecPolicy.Mode.DETACH) {
                autoDetach = true;
            }
        }
        switch (effectiveType) {
            case EMBEDDED: {
                if (!joptions.usesCurrentJava()) {
                    throw new NExecutionException(NMsg.ofC("embedded execution requires the current Java runtime, selected %s",
                            joptions.getJavaCommand()), NExecutionException.ERROR_1);
                }
                return new EmbeddedProcessExecHelper(def, joptions, session.out(), executionContext);
            }
            case SPAWN:
            default: {

                HashMap<String, String> osEnv = new HashMap<>();

                NVersion nutsDependencyVersion = joptions.isJar()
                        ? preparationSession.callWith(() -> CoreNUtils.resolveNutsApiIdsFromDefinition(def).stream()
                                .map(NId::version).filter(Objects::nonNull).findFirst().orElse(null))
                        : joptions.getNutsApiVersion();
                if (nutsDependencyVersion == null) {
                    //what if nuts is added as raw classpath jar?!
                    for (String s : joptions.getClassPathNidStrings()) {
                        NId sid = NId.get(s).orNull();
                        if (sid != null && sid.equalsShortId(NId.getApi("").orNull())) {
                            nutsDependencyVersion = sid.version();
                        } else {
                            Matcher mm = NUTS_JAR_PATTERN.matcher(s);
                            if (mm.find()) {
                                String v = mm.group("v");
                                nutsDependencyVersion = NVersion.get(v).get();
                                break;
                            }
                        }
                    }
                }


                NWorkspaceOptionsBuilder options = createChildOptions(executionContext);
                NWorkspaceOptionsConfig config = new NWorkspaceOptionsConfig().compact(true);
                if (nutsDependencyVersion != null) {
                    config.apiVersion(nutsDependencyVersion);
                    // there is no need to specify api/runtime because we are
                    // willing to run that specific version anyways...
                    options.apiVersion(null);
                    options.runtimeId(null);
                }

                NCmdLine ncmdLine = options.toCmdLine(config);
                if (!joptions.getExtraNutsOptions().isEmpty()) {
                    NCmdLine zzz = NCmdLine.of(joptions.getExtraNutsOptions());
                    while (!zzz.isEmpty()) {
                        List<NArg> z = NWorkspaceCmdLineParser.nextNutsArgument(zzz, options).orNull();
                        if (z == null) {
                            zzz.skip();
                        }
                    }
                }
                List<String> extraStartWithAppArgs = new ArrayList<>();

                if (def.id().equalsShortId(session.workspace().apiId())) {
                    extraStartWithAppArgs.addAll(ncmdLine.toStringList());
                }
                String bootArgumentsString = NCmdLineWriter.of().shellFamily(NShellFamily.SH).formatPlain(ncmdLine.copy());
                if (!NBlankable.isBlank(bootArgumentsString)) {
                    osEnv.put(NConstants.Env.NUTS_BOOT_ARGS, bootArgumentsString);
                }
                osEnv.put(NConstants.Env.NUTS_BOOT_ID, executionContext.definition().id().longName());
                //nuts.export properties should be propagated!!
                Properties sysProperties = System.getProperties();
                for (Object k : sysProperties.keySet()) {
                    String sk = (String) k;
                    if (sk.startsWith("nuts.export.")) {
                        joptions.getJvmArgs().add("-D" + sk + "=" + sysProperties.getProperty(sk));
                    }
                }
                // fix infinite recursion
                int maxDepth = Math.abs(NLiteral.of(sysProperties.getProperty("nuts.export.watchdog.max-depth")).asInt().orElse(24));
                if (maxDepth > 64) {
                    maxDepth = 64;
                }
                int currentDepth = NLiteral.of(sysProperties.getProperty("nuts.export.watchdog.depth")).asInt().orElse(-1);
                currentDepth++;
                if (currentDepth > maxDepth) {
                    session.err().println("[[Process Stack Overflow Error]]");
                    session.err().println("It's very likely that you executed an infinite process creation recursion in your program.");
                    session.err().println("at least " + currentDepth + " (>=" + maxDepth + ") processes were created.");
                    session.err().println("are you aware of such misconception ?");
                    session.err().println("sorry but we need to end all of this disgracefully...");
                    System.exit(233);
                }

                List<NText> xargs = new ArrayList<>();
                List<String> args = new ArrayList<>();

                xargs.add(NText.ofPlain(joptions.getJavaCommand()));
                xargs.addAll(
                        joptions.getJvmArgs().stream()
                                .map(NText::ofPlain)
                                .collect(Collectors.toList())
                );

                args.add(joptions.getJavaCommand());
                args.addAll(joptions.getJvmArgs());

                NDebugString jdb = NDebugString.of(session.debug().orDefault());
                if (jdb.isEnabled()) {
                    int port = jdb.getPort();
                    if (port <= 0) {
                        port = 5005;
                    }
                    int maxPort = jdb.getMaxPort();
                    if (maxPort < port) {
                        maxPort = port + 1000;
                    }
                    port = NetUtils.detectRandomFreeTcpPort(port, maxPort + 1);
                    if (port < 0) {
                        throw new NIllegalArgumentException(NMsg.ofC("unable to resolve valid debug port %d-%d", port, port + 1000));
                    }
                    String ds = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=" + (jdb.isSuspend() ? 'y' : 'n') + ",address=" + port;
                    xargs.add(NText.ofPlain(ds));
                    args.add(ds);
                }

                if (joptions.isJar()) {
                    xargs.add(NText.ofPlain("-jar"));
                    xargs.add(NIdWriter.of().format(def.id()));
                    args.add("-jar");
                    args.add(contentFile.toString());
                } else {
                    xargs.add(NText.ofPlain("--nuts-path"));
                    xargs.add(
                            NTextBuilder.of().appendJoined(
                                    ";", joptions.getClassPathNidStrings()
                            ).immutable()
                    );
                    xargs.add(NText.ofPlain(
                                    joptions.getMainClass()
                            )
                    );

                    if (!joptions.getJ9_modulePath().isEmpty()) {
                        args.add("--module-path");
                        args.add(joptions.getJ9_modulePath().stream().distinct().collect(Collectors.joining(File.pathSeparator)));
                    }
                    if (!joptions.getJ9_upgradeModulePath().isEmpty()) {
                        args.add("--upgradable-module-path");
                        args.add(joptions.getJ9_upgradeModulePath().stream().distinct().collect(Collectors.joining(",")));
                    }
                    if (!joptions.getJ9_addModules().isEmpty()) {
                        args.add("--add-modules");
                        args.add(joptions.getJ9_addModules().stream().distinct().collect(Collectors.joining(",")));
                    }
                    if (!NBlankable.isBlank(joptions.getSplash())) {
                        args.add("-splash:" + NStringUtils.strip(joptions.getSplash()));
                    }
                    List<String> classPathStrings = joptions.getClassPath();
                    if (!classPathStrings.isEmpty()) {
                        args.add("-classpath");
                        args.add(classPathStrings.stream().distinct().collect(Collectors.joining(File.pathSeparator)));
                    }
                    args.add(joptions.getMainClass());
                }

                xargs.addAll(
                        extraStartWithAppArgs.stream()
                                .map(NText::ofPlain)
                                .collect(Collectors.toList())
                );
                xargs.addAll(
                        joptions.getAppArgs().stream()
                                .map(NText::ofPlain)
                                .collect(Collectors.toList())
                );

                args.addAll(extraStartWithAppArgs);
                args.addAll(joptions.getAppArgs());


                return new JavaProcessExecHelper(xargs, joptions, executionContext, def, args, osEnv).autoDetach(autoDetach);

            }

        }
    }


    static class EmbeddedProcessExecHelper extends AbstractSyncIProcessExecHelper {

        private final NDefinition def;
        private final JavaExecutorOptions joptions;
        private final NPrintStream out;
        private final NExecutionContext executionContext;

        public EmbeddedProcessExecHelper(NDefinition def, JavaExecutorOptions joptions, NPrintStream out, NExecutionContext executionContext) {
            super();
            this.def = def;
            this.joptions = joptions;
            this.out = out;
            this.executionContext = executionContext;
        }

        @Override
        public int exec() {
            NSession session = NSession.of();
            if (executionContext.isDry()) {
                List<String> cmdLine = new ArrayList<>();
                cmdLine.add("embedded-java");
                cmdLine.add("-cp");
                cmdLine.add(joptions.getResolvedCP().stream().map(NClasspathEntry::id).filter(NBlankable::isNonBlank)
                        .map(Object::toString)
                        .collect(Collectors.joining(":")));
                cmdLine.add(joptions.getMainClass());
                cmdLine.addAll(joptions.getAppArgs());

                NOut.println(NMsg.ofC("[dry] %s",
                        NTextBuilder.of()
                                .append("exec", NTextStyle.pale())
                                .append(" ")
                                .append(NCmdLine.of(cmdLine))
                ));
                return NExecutionException.SUCCESS;
            }
            //we must make a copy not to alter caller session

            if (session.out() != null) {
                NOut.flush();
            }
            NClassLoader classLoader;
            Throwable th = null;
            try {
                classLoader = NClassLoader.ofPreferred(
                        def.id().toString(),
                        null,//getSession().getWorkspace().config().getBootClassLoader(),
                        joptions.getResolvedCP().toArray(new NClasspathEntry[0])
                );
                if (joptions.getMainClass() == null) {
                    if (joptions.isJar()) {
                        throw new NIllegalArgumentException(NMsg.ofC("jar mode and embedded mode are exclusive for %s", def.id()));
                    } else {
                        throw new NIllegalArgumentException(NMsg.ofC("unable resolve class name for %s", def.id()));
                    }
                }
                Class<?> cls = Class.forName(joptions.getMainClass(), true, classLoader.asClassLoader());
                Map<String, String> newEnv = new HashMap<>(NWorkspaceExt.of().getSysEnv());
                newEnv.putAll(executionContext.env());
                newEnv.putAll(NExecutionContextUtils.defaultEnv(def));
                ((DefaultNExecutionContext) executionContext).env().clear();
                ((DefaultNExecutionContext) executionContext).env().putAll(newEnv);
                th = session.copy().callWith(() -> {
                    Throwable th2 = null;
                    try {
                        new ClassloaderAwareRunnableImpl(def.id(), classLoader.asClassLoader(), cls, session, joptions, executionContext).runAndWaitFor();
                    } catch (InvocationTargetException e) {
                        th2 = e.getTargetException();
                    } catch (MalformedURLException | NoSuchMethodException | SecurityException
                             | IllegalAccessException | IllegalArgumentException
                             | ClassNotFoundException e) {
                        th2 = e;
                    } catch (Throwable ex) {
                        th2 = ex;
                    }
                    return th2;
                });
            } catch (Throwable ex) {
                th = ex;
            }
            if (th != null) {
                if (!(th instanceof NExecutionException)) {
                    NWorkspaceExt.of().getModel().recomm.trackRecommendationsAsync(new RequestQueryInfo(def.id().toString(), th), NRecommendationPhase.EXEC, false);
                    // keep the exit code carried by the application's exception, if any
                    throw new NExecutionException(
                            NMsg.ofC("error executing %s : %s", def.id(), th)
                            , th, NException.resolveExitCode(th).orElse(NExecutionException.ERROR_255));
                }
                NExecutionException nex = (NExecutionException) th;
                if (nex.exitCode() != NExecutionException.SUCCESS) {
                    if (def != null) {
                        NWorkspaceExt.of().getModel().recomm.trackRecommendationsAsync(new RequestQueryInfo(def.id().toString(), nex), NRecommendationPhase.EXEC, false);
                    }
                    // was rewrapped with the default code (255), losing the application's exit code
                    throw new NExecutionException(NMsg.ofC("error executing %s : %s", def == null ? null : def.id(), th), th, nex.exitCode());
                }
            }
            return NExecutionException.SUCCESS;
        }
    }

}
