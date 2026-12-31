package net.thevpc.nuts.runtime.standalone.workspace.cmd.exec;

import net.thevpc.nuts.runtime.standalone.util.CoreNConfigFiles;
import net.thevpc.nuts.core.*;

import net.thevpc.nuts.artifact.NIdLocation;

import net.thevpc.nuts.artifact.*;
import net.thevpc.nuts.command.*;
import net.thevpc.nuts.internal.rpi.NDependencyFilterRPI;
import net.thevpc.nuts.log.NLog;
import net.thevpc.nuts.log.NMsgIntent;
import net.thevpc.nuts.net.NConnectionString;
import net.thevpc.nuts.platform.NEnv;
import net.thevpc.nuts.pipeline.NStream;
import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.runtime.standalone.DefaultNDescriptorBuilder;
import net.thevpc.nuts.runtime.standalone.NWorkspaceProfilerImpl;
import net.thevpc.nuts.runtime.standalone.definition.DefaultNDefinitionBuilder;
import net.thevpc.nuts.runtime.standalone.extension.NExtensionUtils;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.local.internal.DefaultInternalNExecutableCommand;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.local.internal.NInternalCommand;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.service.DefaultNServiceInternalExecutable;
import net.thevpc.nuts.security.NSecurityManager;
import net.thevpc.nuts.spi.NExecTargetSPI;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.text.NText;
import net.thevpc.nuts.time.NCronScheduler;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.cmdline.NArg;
import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.ext.NExtensions;
import net.thevpc.nuts.io.*;
import net.thevpc.nuts.runtime.standalone.app.cmdline.NCmdLineUtils;
import net.thevpc.nuts.runtime.standalone.definition.DefaultNInstallInfo;
import net.thevpc.nuts.runtime.standalone.descriptor.parser.NDescriptorContentResolver;
import net.thevpc.nuts.runtime.standalone.executor.NExecutionContextUtils;
import net.thevpc.nuts.runtime.standalone.io.util.CoreIOUtils;
import net.thevpc.nuts.runtime.standalone.io.util.URLBuilder;
import net.thevpc.nuts.runtime.standalone.io.util.ZipOptions;
import net.thevpc.nuts.runtime.standalone.io.util.ZipUtils;
import net.thevpc.nuts.runtime.standalone.repository.impl.main.NInstalledRepository;
import net.thevpc.nuts.runtime.standalone.security.util.CoreDigestHelper;
import net.thevpc.nuts.runtime.standalone.util.filters.CoreFilterUtils;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.NExecutableInformationExt;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.NExecutionContextBuilder;
import net.thevpc.nuts.runtime.standalone.executor.ArtifactExecutorComponent;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.bundle.DefaultNBundleInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.deploy.DefaultNDeployInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.local.artifact.DefaultNArtifactExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.local.open.DefaultNOpenExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.local.path.DefaultNArtifactPathExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.local.system.DefaultNSystemExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.remote.ssh.system.DefaultNSystemExecutableRemote;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.remote.ssh.artifact.DefaultSpawnExecutableNutsRemote;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.fetch.DefaultNFetchInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.help.DefaultNHelpInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.info.DefaultNInfoInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.install.DefaultNInstallInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.install.DefaultNReinstallInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.license.DefaultNLicenseInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.prepare.DefaultNPrepareInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.push.DefaultNPushInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.search.DefaultNSearchInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.local.alias.DefaultNAliasExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.settings.DefaultNSettingsInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.undeploy.DefaultNUndeployInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.uninstall.DefaultNUninstallInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.update.DefaultNCheckUpdatesInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.update.DefaultNUpdateInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.version.DefaultNVersionInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.welcome.DefaultNWelcomeInternalExecutable;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.which.DefaultNWhichInternalExecutable;
import net.thevpc.nuts.runtime.standalone.xtra.expr.StringPlaceHolderParser;
import net.thevpc.nuts.artifact.NDependencySolver;
import net.thevpc.nuts.spi.NExecutorComponent;
import net.thevpc.nuts.mon.NChronometer;
import net.thevpc.nuts.util.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * type: Command Class
 *
 * @author thevpc
 */
@NScore(fixed = NScorable.DEFAULT_SCORE)
public class DefaultNExec extends AbstractNExec {

    public DefaultNExec() {
        super();
    }

    private void refactorCommand() {
        if (commandDefinition() != null) {
            return;
        }
        boolean someUpdates = true;
        while (someUpdates) {
            someUpdates = false;
            List<String> command0 = new ArrayList<>(command());
            if (!command0.isEmpty()) {
                String cmd = command0.get(0);
                if ("exec".equals(cmd)) {
                    NCmdLine cmdLine = NCmdLine.of(command0);
                    cmdLine.skip(); //skip exec
                    clearCommand();
                    while (cmdLine.hasNext()) {
                        configureFirst(cmdLine);
                    }
                    someUpdates = true;
                } else if ("-".equals(cmd)) {
                    List<String> newCmd = new ArrayList<>();
                    newCmd.add(NConstants.Ids.NSH);
                    //remove the dash
                    command0.remove(0);
                    if (!command0.isEmpty()) {
                        newCmd.add("-c");
                        newCmd.addAll(command0);
                    }
                    clearCommand();
                    command(newCmd);
                    someUpdates = true;
                } else if (NArg.of(cmd).isOption()) {
                    ArrayList<String> aa = new ArrayList<>();
                    aa.add("exec");
                    aa.addAll(command0);
                    clearCommand();
                    command(aa);
                    someUpdates = true;
                }
            }
        }
    }

    @Override
    public NOptional<NExecutableInformation> which() {
        NSession session = NSession.of();
        refactorCommand();

        NExecutionType executionType = this.executionType();
        NRunAs runAs = this.runAs();
        if (executionType == null) {
            executionType = session.executionType().orDefault();
        }
        if (executionType == null) {
            executionType = NExecutionType.SPAWN;
        }
        switch (executionType) {
            case OPEN: {
                NAssert.requireNamedNonBlank(command, "command");
                NConnectionString connectionString = connectionString();
                if (!NBlankable.isBlank(connectionString)) {
                    throw new NIllegalArgumentException(NMsg.ofC("cannot run %s command remotely", executionType));
                }
                String[] ts = command.toArray(new String[0]);
                DefaultNOpenExecutable openExec = new DefaultNOpenExecutable(ts, executorOptions(), this);
                if (openExec.effectiveOpenExecutable() == null) {
                    return NOptional.ofNamedEmpty(NMsg.ofC("open handler for: %s", ts[0]));
                }
                if (!ts[0].matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
                    Path p = Paths.get(ts[0]);
                    if (!Files.exists(p)) {
                        return NOptional.ofNamedEmpty(NMsg.ofC("file to open: %s", ts[0]));
                    }
                }
                return NOptional.of(openExec);
            }
            case SYSTEM: {
                NExecutionType finalExecutionType = executionType;
                NAssert.requireNull(commandDefinition(), () -> NMsg.ofC("unable to run artifact as %s cmd", finalExecutionType));
                NAssert.requireNamedNonBlank(command, "command");
                String[] ts = command.toArray(new String[0]);
                List<String> tsl = new ArrayList<>(Arrays.asList(ts));

                NConnectionString cs = connectionString();
                NEnv env = NEnv.of(cs);
                NOptional<String> resolved = env.which(ts[0]);
                if (resolved.isEmpty()) {
                    return NOptional.ofNamedEmpty(NMsg.ofC("system command: %s", ts[0]));
                }
                tsl.set(0, resolved.get());

                RemoteInfo0 remoteInfo0 = resolveRemoteInfo0();
                if (remoteInfo0 != null) {
                    return NOptional.of(new DefaultNSystemExecutableRemote(
                            remoteInfo0.commExec, tsl.toArray(new String[0]),
                            executorOptions(),
                            this,
                            remoteInfo0.in0,
                            remoteInfo0.out0,
                            remoteInfo0.err0
                    ));
                } else {
                    return NOptional.of(new DefaultNSystemExecutable(
                            tsl.toArray(new String[0]),
                            executorOptions(),
                            this
                    ));
                }
            }
            case SPAWN:
            case EMBEDDED: {
                if (commandDefinition() != null) {
                    RemoteInfo0 remoteInfo0 = resolveRemoteInfo0();
                    if (remoteInfo0 != null) {
                        String[] ts = command == null ? new String[0] : command.toArray(new String[0]);
                        return NOptional.of(new DefaultSpawnExecutableNutsRemote(remoteInfo0.commExec,
                                commandDefinition(),
                                commandDefinition().id().toString(),
                                NCmdLine.of(ts).toString(),
                                ts, executorOptions(), this, remoteInfo0.in0, remoteInfo0.out0, remoteInfo0.err0));
                    } else {
                        String[] ts = command == null ? new String[0] : command.toArray(new String[0]);
                        NExecutableInformationExt exec = ws_execDef(commandDefinition(), commandDefinition().id().longName(), ts, executorOptions(), workspaceOptions, env, directory, failFast,
                                executionType, runAs);
                        if (exec == null || exec.type() == NExecutableType.UNKNOWN) {
                            return NOptional.ofNamedEmpty(NMsg.ofC("command: %s", commandDefinition().id()));
                        }
                        return NOptional.of(exec);
                    }
                } else {
                    NAssert.requireNamedNonBlank(command, "command");
                    String[] ts = command.toArray(new String[0]);
                    NExecutableInformationExt exec = null;
                    try {
                        exec = execEmbeddedOrExternal(ts, executorOptions(), workspaceOptions(), session);
                    } catch (NArtifactNotFoundException ex) {
                        return NOptional.ofNamedEmpty(NMsg.ofC("command: %s", ts[0]));
                    }
                    if (exec == null || exec.type() == NExecutableType.UNKNOWN) {
                        return NOptional.ofNamedEmpty(NMsg.ofC("command: %s", ts[0]));
                    }
                    return NOptional.of(exec);
                }
            }
            default: {
                throw new NUnsupportedArgumentException(NMsg.ofC("invalid execution type %s", executionType));
            }
        }
    }

    private void runLoop(NExecutableInformationExt exec) {
        int count = 0;
        NExecutionException err = null;
        while (true) {
            err = null;
            try {
                runOnce(exec);
            } catch (NExecutionException e) {
                err = e;
            }
            count++;
            if (this.multipleRunsMaxCount >= 0) {
                if (count >= this.multipleRunsMaxCount) {
                    break;
                }
            }
            if (executionTime.toMillis() <= multipleRunsMinTimeMs) {
                //exec exited too fast
                break;
            }
            if (multipleRunsSafeTimeMs > 0) {
                NWorkspaceProfilerImpl.sleep(multipleRunsSafeTimeMs, "DefaultNExecCmd::runLoop");
            }
        }
        if (err != null) {
            throw err;
        }
    }

    private void runOnceOrMultiple(NExecutableInformationExt exec) {
        if (this.multipleRuns || !NBlankable.isBlank(this.multipleRunsCron)) {
            if (NBlankable.isBlank(this.multipleRunsCron)) {
                runLoop(exec);
            } else {
                if (this.multipleRuns) {
                    runLoop(exec);
                } else {
                    runCron(exec);
                }
            }
        } else {
            runOnce(exec);
        }
    }

    /**
     * Runs the command on the given cron expression until the process is
     * interrupted, or until {@code --rerun-max-count} runs happened.
     */
    private void runCron(NExecutableInformationExt exec) {
        NCronScheduler scheduler = NCronScheduler.builder()
                .daemon(false)
                .build();
        CountDownLatch stopped = new CountDownLatch(1);
        AtomicInteger count = new AtomicInteger();
        scheduler.schedule("exec", this.multipleRunsCron, () -> {
            runOnce(exec);
            if (this.multipleRunsMaxCount > 0
                    && count.incrementAndGet() >= this.multipleRunsMaxCount) {
                stopped.countDown();
            }
        }).start();
        try {
            stopped.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            scheduler.stop();
        }
    }

    private void runOnce(NExecutableInformationExt exec) {
        executed = true;
        executionTime = null;
        NChronometer chrono = NChronometer.of();
        try {
            int exitCode = NExecutionException.SUCCESS;
            try {
                exitCode = exec.execute();
            } catch (NExecutionException ex) {
                String p = getExtraErrorMessage();
                if (p != null) {
                    resultException = new NExecutionException(
                            NMsg.ofC("execution failed with code %s and message : %s", ex.exitCode(), p),
                            ex, ex.exitCode());
                } else {
                    resultException = ex;
                }
            } catch (Exception ex) {
                String p = getExtraErrorMessage();
                int exceptionExitCode = NException.resolveExitCode(ex).orElse(NExecutionException.ERROR_255);
                if (exceptionExitCode != NExecutionException.SUCCESS) {
                    if (!NBlankable.isBlank(p)) {
                        resultException = new NExecutionException(
                                NMsg.ofC("execution of (%s) failed with code %s ; error was : %s ; notes : %s", exec, exceptionExitCode, ex, p),
                                ex, exceptionExitCode);
                    } else {
                        resultException = new NExecutionException(
                                NMsg.ofC("execution of (%s) failed with code %s ; error was : %s", exec, exceptionExitCode, ex),
                                ex, exceptionExitCode);
                    }
                }
            }
            if (resultException == null) {
                if (exitCode != NExecutionException.SUCCESS) {
                    resultException = new NExecutionException(
                            NMsg.ofC("execution of (%s) failed with code %s", exec, exitCode),
                            exitCode);
                }
            }
            if (resultException != null && resultException.exitCode() != NExecutionException.SUCCESS && failFast) {
                throw resultException;
//            checkFailFast(result.getExitCode());
            }
        } finally {
            chrono.stop();
            executionTime = chrono.duration();
        }
    }

    @Override
    public NExec run() {
        NOptional<NExecutableInformation> whichOpt = which();
        if (whichOpt.isEmpty()) {
            NExecutionException ex = new NExecutionException(whichOpt.message().get(), NExecutionException.ERROR_1);
            resultException = ex;
            executed = true;
            if (failFast) {
                throw ex;
            }
            return this;
        }
        try (NExecutableInformationExt exec = (NExecutableInformationExt) whichOpt.get()) {
            runOnceOrMultiple(exec);
        }
        return this;
    }

    private NExecutableInformationExt execEmbeddedOrExternal(String[] cmd, List<String> executorOptions, List<String> workspaceOptions, NSession prepareSession) {
        NSession session = NSession.of();
        NAssert.requireNamedNonBlank(cmd, "command");
        String[] args = new String[cmd.length - 1];
        System.arraycopy(cmd, 1, args, 0, args.length);
        String cmdName = cmd[0];
        //resolve internal commands!
        NExecutionType executionType = executionType();
        if (executionType == null) {
            executionType = session.executionType().orDefault();
        }
        if (executionType == null) {
            executionType = NExecutionType.SPAWN;
        }
        NRunAs runAs = runAs();
        CmdKind cmdKind = null;
        NId goodId = null;
        String goodKw = null;
        boolean forceInstalled = false;
        if (cmdName.endsWith("!")) {
            goodId = NId.get(cmdName.substring(0, cmdName.length() - 1)).orNull();
            if (goodId != null) {
                forceInstalled = true;
            }
        } else {
            goodId = NId.get(cmdName).orNull();
        }

        if (cmdName.equalsIgnoreCase(".") || cmdName.equals("..")) {
            cmdKind = CmdKind.PATH;
        } else if (cmdName.contains("/") || cmdName.contains("\\")) {
            if (goodId != null) {
                cmdKind = CmdKind.ID;
            } else {
                cmdKind = CmdKind.PATH;
            }
        } else if (cmdName.contains(":") || cmdName.contains("#")) {
            if (goodId != null) {
                cmdKind = CmdKind.ID;
            } else {
                throw new NArtifactNotFoundException(null, NMsg.ofC("unable to resolve id %s", cmdName));
            }
        } else {
            if (cmdName.endsWith("!")) {
                //name that terminates with '!'
                goodKw = cmdName.substring(0, cmdName.length() - 1);
                forceInstalled = true;
            } else {
                goodKw = cmdName;
            }
            cmdKind = CmdKind.KEYWORD;
        }
        switch (cmdKind) {
            case PATH: {
                RemoteInfo0 remoteInfo0 = resolveRemoteInfo0();
                if (remoteInfo0 != null) {
                    NAssert.requireNamedNonBlank(command, "command");
                    List<String> ts = new ArrayList<>(command);
                    return new DefaultSpawnExecutableNutsRemote(remoteInfo0.commExec, null,
                            !ts.isEmpty() ? ts.get(0) : "",
                            (!NBlankable.isBlank(connectionString()) && ts.size() == 1) ? ts.get(0) : NCmdLine.of(ts).toString(),
                            ts.toArray(new String[0]), executorOptions(), this, remoteInfo0.in0, remoteInfo0.out0, remoteInfo0.err0);
                } else {
                    CharacterizedExecFile c = null;
                    NPath path = null;
                    try {
                        path = NPath.of(cmdName);
//                        path.getName();
                        c = characterizeForExec(path, executorOptions);
                    } catch (Exception ex) {
                        //
                    }
                    if (c != null && c.getDescriptor()!=null && !NBlankable.isBlank(c.getDescriptor().installer())) {
                        NDescriptor descriptor = c.getDescriptor();
                        if (descriptor != null) {
                            try {
                                descriptor = NWorkspace.of().resolveEffectiveDescriptor(descriptor, new NDescriptorEffectiveConfig().setIgnoreCurrentEnvironment(true));
                            } catch (NArtifactNotFoundException ex) {
                                //ignore
                                _LOG()
                                        .log(NMsg.ofC("executable artifact descriptor found, but one of its parents or dependencies is not: %s : missing %s", descriptor.id(),
                                                        ex.id())
                                                .asWarningAlert()
                                        );
                                throw ex;
                            }
                            NId _id = descriptor.id();

                            NDefinitionBuilder nutToRun = new DefaultNDefinitionBuilder()
                                    .id(_id.longId())
                                    .dependency(_id.toDependency())
                                    .descriptor(descriptor)
                                    .content(NPath.of(c.getContentFile()).userCache(false).userTemporary(!c.getTemps().isEmpty()))
                                    .installInformation(DefaultNInstallInfo.notInstalled(_id));

                            NDependencySolver resolver = NDependencySolver.of();
                            NDependencyFilterRPI ff = NDependencyFilterRPI.of();

                            resolver
                                    .repositoryFilter(null)
                                    .dependencyFilter(ff.byScope(NDependencyScopePattern.RUN)
                                            //                            .and(ff.byOptional(getOptional())
                                            //                            ).and(getDependencyFilter())
                                    );
                            for (NDependency dependency : descriptor.dependencies()) {
                                resolver.add(dependency);
                            }
                            nutToRun.dependencies(resolver.solve());
                            NDefinition nd = nutToRun.build();
                            try {
                                NExecutorComponentAndContext ec = this.ws_execId2(nd, cmdName, args, executorOptions, workspaceOptions, this.env(),
                                        this.directory(), this.isFailFast(), true,
                                        this.in(),
                                        this.out(),
                                        this.err(),
                                        executionType, runAs);
                                return new DefaultNArtifactPathExecutable(cmdName, args, executorOptions, workspaceOptions, executionType, runAs, this, nd, c, null, ec);
                            } catch (Exception ex) {
                                //fallback to other cases
                                c.close();
                            }
                        } else {
                            c.close();
                        }
                    }
                    if (path != null) {
                        if (path.isLocal() && path.isRegularFile()) {
                            List<String> cmdArr = new ArrayList<>();
                            cmdArr.add(cmdName);
                            cmdArr.addAll(Arrays.asList(args));
                            return new DefaultNSystemExecutable(cmdArr.toArray(new String[0]), executorOptions, this);
                        }
                        List<String> cmdArr = new ArrayList<>();
                        cmdArr.add(cmdName);
                        cmdArr.addAll(Arrays.asList(args));
                        return new DefaultUnknownExecutable(cmdArr.toArray(new String[0]), this,executorOptions);
                    }
                    throw new NArtifactNotFoundException(goodId, NMsg.ofC("unable to resolve id %s", path));
                }
            }
            case ID: {
                IdOrSysPath isp=findExecId(goodId, prepareSession, forceInstalled, true);
                NId idToExec = (isp!=null && isp.id!=null)?isp.id:null;
                RemoteInfo0 remoteInfo0 = resolveRemoteInfo0();
                if (remoteInfo0 != null) {
                    NAssert.requireNamedNonBlank(command, "command");
                    List<String> ts = new ArrayList<>(command);
                    if (ts.isEmpty()) {
                        throw new NUnsupportedArgumentException(NMsg.ofP("missing command"));
                    }
                    String id = ts.get(0);
                    ts.remove(0);
                    NDefinition def2 = NSearch.of()
                            .addId(id)
                            .latest(true)
                            .dependencyFilter(NDependencyFilter.ofRunnable())
                            .failFast(true)
                            .getResultDefinitions()
                            .findFirst().get();
                    return new DefaultSpawnExecutableNutsRemote(remoteInfo0.commExec, def2, id,
                            NCmdLine.of(ts).toString(),
                            ts.toArray(new String[0]), executorOptions(), this, remoteInfo0.in0, remoteInfo0.out0, remoteInfo0.err0);

                } else {
                    if (idToExec != null) {
                        return ws_execId(idToExec, cmdName, args, executorOptions, workspaceOptions, executionType, runAs);
                    } else {
                        throw new NArtifactNotFoundException(goodId.longId());
                    }
                }
            }
            case KEYWORD: {
                Map<String, NInternalCommand> internalCommands = NWorkspaceExt.of().getCommandModel().getInternalCommands();
                NInternalCommand ic = internalCommands.get(goodKw);
                if (ic != null) {
                    RemoteInfo0 remoteInfo0 = resolveRemoteInfo0();
                    if (remoteInfo0 != null) {
                        return _runRemoteInternalCommand(goodKw, remoteInfo0);
                    }
                    return new DefaultInternalNExecutableCommand(ic, args, this,executorOptions);
                }
                NExecutableInformationExt builtinExec = createBuiltinKeywordExecutable(goodKw, args,executorOptions);
                if (builtinExec != null) {
                    RemoteInfo0 remoteInfo0 = resolveRemoteInfo0();
                    if (remoteInfo0 != null) {
                        return _runRemoteInternalCommand(goodKw, remoteInfo0);
                    }
                    return builtinExec;
                }
                RemoteInfo0 remoteInfo0 = resolveRemoteInfo0();
                if (remoteInfo0 != null) {
                    NExecutionType finalExecutionType = executionType;
                    NAssert.requireNull(commandDefinition(), () -> NMsg.ofC("unable to run artifact as %s cmd", finalExecutionType));
                    NAssert.requireNamedNonBlank(command, "command");
                    String[] ts = command.toArray(new String[0]);
                    return new DefaultNSystemExecutableRemote(
                            remoteInfo0.commExec, ts,
                            executorOptions(),
                            this,
                            remoteInfo0.in0,
                            remoteInfo0.out0,
                            remoteInfo0.err0
                    );
                }
                NCustomCmd customCmd = NWorkspace.of().findCommand(goodKw);
                if (customCmd != null) {
                    NCmdExecOptions o = new NCmdExecOptions().executorOptions(executorOptions).directory(directory).failFast(failFast)
                            .executionType(executionType).setEnv(env);
                    return new DefaultNAliasExecutable(customCmd, o, args, this,executorOptions);
                } else {
                    IdOrSysPath isp = null;
                    if (goodId != null) {
                        isp = findExecId(goodId, prepareSession, forceInstalled, true);
                    }
                    if (isp == null) {
                        NOptional<String> sw = NEnv.of(connectionString()).which(cmdName);
                        if (sw.isPresent()) {
                            // a nuts-generated launcher found on PATH is bound to the workspace that
                            // generated it (e.g. ~/.local/share/nuts/bin/ws/default-workspace/.../nsh).
                            // Running it would silently switch workspace (ignoring -w / --sandbox and
                            // this workspace's runtime), so run its artifact here instead.
                            NId launcherId = readForeignNutsLauncherId(sw.get());
                            if (launcherId != null) {
                                isp = new IdOrSysPath(launcherId);
                            } else {
                                isp = new IdOrSysPath(sw.get());
                            }
                        }
                    }
                    if (isp != null) {
                        if (isp.id != null) {
                            return ws_execId(isp.id, cmdName, args, executorOptions, workspaceOptions, executionType, runAs);
                        }
                        if (isp.sysPath != null) {
                            List<String> cmdArr = new ArrayList<>();
                            cmdArr.add(isp.sysPath);
                            cmdArr.addAll(Arrays.asList(args));
                            RemoteInfo0 remoteInfo01 = resolveRemoteInfo0();
                            if (remoteInfo01 != null) {
                                return new DefaultNSystemExecutableRemote(
                                        remoteInfo01.commExec, cmdArr.toArray(new String[0]),
                                        executorOptions,
                                        this,
                                        remoteInfo01.in0,
                                        remoteInfo01.out0,
                                        remoteInfo01.err0
                                );
                            } else {
                                return new DefaultNSystemExecutable(cmdArr.toArray(new String[0]), executorOptions, this);
                            }
                        }
                    }
                    List<String> cmdArr = new ArrayList<>();
                    cmdArr.add(cmdName);
                    cmdArr.addAll(Arrays.asList(args));
                    return new DefaultUnknownExecutable(cmdArr.toArray(new String[0]), this,executorOptions);
                }
            }
        }
        throw new NArtifactNotFoundException(goodId, NMsg.ofC("unable to resolve id %s", cmdName));
    }

    /**
     * Returns the local executable for a well-known built-in keyword command,
     * or {@code null} if {@code kw} is not a built-in keyword.
     * This method has no side-effects and must not be called before resolving
     * higher-priority matches (dynamic internal commands, remote execution).
     */
    private NExecutableInformationExt createBuiltinKeywordExecutable(String kw, String[] args, List<String> executorOptions) {
        switch (kw) {
            case "update":        return new DefaultNUpdateInternalExecutable(args, this,executorOptions);
            case "check-updates": return new DefaultNCheckUpdatesInternalExecutable(args, this,executorOptions);
            case "install":       return new DefaultNInstallInternalExecutable(args, this,executorOptions);
            case "reinstall":     return new DefaultNReinstallInternalExecutable(args, this,executorOptions);
            case "uninstall":     return new DefaultNUninstallInternalExecutable(args, this,executorOptions);
            case "deploy":        return new DefaultNDeployInternalExecutable(args, this,executorOptions);
            case "undeploy":      return new DefaultNUndeployInternalExecutable(args, this,executorOptions);
            case "push":          return new DefaultNPushInternalExecutable(args, this,executorOptions);
            case "fetch":         return new DefaultNFetchInternalExecutable(args, this,executorOptions);
            case "search":        return new DefaultNSearchInternalExecutable(args, this,executorOptions);
            case "version":       return new DefaultNVersionInternalExecutable(args, this,executorOptions);
            case "prepare":       return new DefaultNPrepareInternalExecutable(args, this,executorOptions);
            case "license":       return new DefaultNLicenseInternalExecutable(args, this,executorOptions);
            case "bundle":        return new DefaultNBundleInternalExecutable(args, this,executorOptions);
            case "help":          return new DefaultNHelpInternalExecutable(args, this,executorOptions);
            case "welcome":       return new DefaultNWelcomeInternalExecutable(args, this,executorOptions);
            case "info":          return new DefaultNInfoInternalExecutable(args, this,executorOptions);
            case "which":         return new DefaultNWhichInternalExecutable(args, this,executorOptions);
            case "exec":          return new DefaultNExecInternalExecutable(args, this,executorOptions);
            case "settings":      return new DefaultNSettingsInternalExecutable(args, this,executorOptions);
            case "service":       return new DefaultNServiceInternalExecutable(args, this,executorOptions);
            default:              return null;
        }
    }

    private NExecutableInformationExt _runRemoteInternalCommand(String goodKw, RemoteInfo0 remoteInfo0) {
        return new DefaultSpawnExecutableNutsRemote(remoteInfo0.commExec, null/*def2*/, goodKw,
                NCmdLine.of(command).toString(),
                command.toArray(new String[0]), executorOptions(), this, remoteInfo0.in0, remoteInfo0.out0, remoteInfo0.err0);
    }
    /**
     * returns the artifact id declared by a nuts-generated launcher script
     * (header section {@code # START-ID} ... {@code # END-ID}), or null when
     * {@code file} is not such a launcher.
     */
    private static NId readForeignNutsLauncherId(String file) {
        NId id = readNutsLauncherId(file);
        if (id == null || NConstants.Ids.NUTS_GROUP_ID.equals(id.groupId())) {
            // the 'nuts' launcher itself (and its siblings) stays a system command
            return null;
        }
        return id;
    }

    private static NId readNutsLauncherId(String file) {
        try {
            Path p = Paths.get(file);
            if (!Files.isRegularFile(p) || Files.size(p) > 64 * 1024) {
                return null;
            }
            boolean inId = false;
            int count = 0;
            try (java.io.BufferedReader r = Files.newBufferedReader(p, java.nio.charset.StandardCharsets.UTF_8)) {
                String line;
                while ((line = r.readLine()) != null && count++ < 40) {
                    String t = line.trim();
                    if (!t.startsWith("#") && !t.startsWith("::") && !t.startsWith("rem ") && !t.startsWith("REM ")) {
                        if (t.isEmpty()) {
                            continue;
                        }
                        return null;
                    }
                    String c = t.replaceFirst("^(#+|::|rem |REM )", "").trim();
                    if (c.equals("START-ID")) {
                        inId = true;
                    } else if (c.equals("END-ID")) {
                        return null;
                    } else if (inId && !c.isEmpty()) {
                        return NId.get(c).orNull();
                    }
                }
            }
        } catch (Exception ex) {
            //not a readable text launcher
        }
        return null;
    }

    protected static class IdOrSysPath{
        NId id;
        String sysPath;

        public IdOrSysPath(NId id) {
            this.id = id;
        }

        public IdOrSysPath(String sysPath) {
            this.sysPath = sysPath;
        }
    }

    protected IdOrSysPath findExecId(NId nid, NSession traceSession, boolean forceInstalled, boolean ignoreIfUserCommand) {
        if (nid == null) {
            return null;
        }
        switch (NStringUtils.firstNonNull(nid.shortName(), "")) {
            case NConstants.Ids.NUTS_APP_ARTIFACT_ID: {
                nid = nid.builder().groupId(NConstants.Ids.NUTS_GROUP_ID).build();
                break;
            }
            case NConstants.Ids.NUTS_API:{
                nid = nid.builder().artifactId(NConstants.Ids.NUTS_APP_ARTIFACT_ID).groupId(NConstants.Ids.NUTS_GROUP_ID).build();
                break;
            }
            case NConstants.Ids.NUTS_RUNTIME:
            case NConstants.Ids.NUTS_API_ARTIFACT_ID:
            case NConstants.Ids.NUTS_RUNTIME_ARTIFACT_ID:
            case "net.thevpc.nuts:nuts-boot":
            case "nuts-boot":
            case "net.thevpc.nuts:nuts-lib":
            case "nuts-lib": {
                throw new NArtifactNotFoundException(nid, NMsg.ofC("%s is not executable", nid));
            }
        }
        if (NConstants.Ids.NUTS_APP_ARTIFACT_ID.equals(nid.shortName())) {
            nid = nid.builder().groupId(NConstants.Ids.NUTS_GROUP_ID).build();
        }
        NTerminal.of().printProgress(NMsg.ofC("start searching for %s", nid));
        NInstalledRepository installed = NWorkspaceExt.of().getInstalledRepository();
        NId ff = NSearch.of(nid)
                .repositoryFilter(NRepositoryFilter.ofInstalledRepo())
                .fetchStrategy(NFetchStrategy.OFFLINE).latest(true).failFast(false)
                .definitionFilter(NDefinitionFilter.ofDeployed(true))
                .getResultIds().jstream()
                .min(Comparator.comparing(x -> !installed.isDefaultVersion(x))).orElse(null);
        if (ff == null) {
            if (!forceInstalled) {
                if (ignoreIfUserCommand) {
                    NOptional<String> sysCommand = NWorkspace.of().findSysCommand(nid.toString());
                    if(sysCommand.isPresent()) {
                        NId launcherId = readForeignNutsLauncherId(sysCommand.get());
                        if (launcherId == null) {
                            return new IdOrSysPath(sysCommand.get());
                        }
                        // launcher generated by a (possibly other) workspace: resolve its
                        // artifact in this workspace instead of switching workspace
                        nid = launcherId;
                    }
                }
                //now search online
                // this helps recover from "invalid default parseVersion" issue
                if (traceSession.isPlainTrace()) {
                    traceSession.out().println(NMsg.ofC("%s is %s, will search for it...",
                            nid,
                            NText.ofStyledError("not installed")
                    ));
                    traceSession.out().flush();
                }
                ff = NSearch.of(nid)
                        .fetchStrategy(NFetchStrategy.OFFLINE)
                        .dependencyFilter(NDependencyFilter.ofRunnable())
                        .failFast(false)
                        .latest(true)
                        .getResultIds().findFirst().orElse(null);
                if (ff == null && NSession.of().fetchStrategy().orElse(NFetchStrategy.ONLINE) != NFetchStrategy.OFFLINE) {
                    if (traceSession.isPlainTrace()) {
                        traceSession.out().println(NMsg.ofC("%s is %s, will search for it online. Type %s to stop...",
                                nid,
                                NText.ofStyledError("not installed"),
                                NText.ofStyledError("CTRL^C")
                        ));
                        traceSession.out().flush();
                    }
                    ff = NSearch.of(nid)
                            .fetchStrategy(NFetchStrategy.ONLINE)
                            .dependencyFilter(NDependencyFilter.ofRunnable())
                            .failFast(false)
                            .latest(true)
                            .getResultIds().findFirst().orElse(null);
                }
            }
        }
        if (ff == null) {
            return null;
        } else {
            return new IdOrSysPath(ff);
        }
    }

    public boolean isUserCommand(String s) {
        return NWorkspace.of().findSysCommand(s).isPresent();
    }

    protected NExecutableInformationExt ws_execId(NId goodId, String commandName, String[] appArgs, List<String> executorOptions,
                                                  List<String> workspaceOptions, NExecutionType executionType, NRunAs runAs) {
        NDefinition def = NFetch.of(goodId.builder().repository(null).build())
                .failFast(false)
                .fetchStrategy(NFetchStrategy.OFFLINE)
                .dependencyFilter(NDependencyFilter.ofRunnable())
                .repositoryFilter(NRepositoryFilter.ofInstalledRepo())
                .getResultDefinition();
        if (def == null) {
            if (NWorkspaceExt.of().getInstalledRepository().getInstallStatus(goodId).isInstalled()) {
                throw new NArtifactNotFoundException(goodId, NMsg.ofC("installed descriptor is missing for %s", goodId));
            }
            def = NFetch.of(goodId)
                    .failFast(true)
                    .dependencyFilter(NDependencyFilter.ofRunnable())
                    .getResultDefinition();
        }
        return ws_execDef(def, commandName, appArgs, executorOptions, this.workspaceOptions, env, directory, failFast, executionType, runAs);
    }

    protected NExecutableInformationExt ws_execDef(NDefinition def, String commandName, String[] appArgs, List<String> executorOptions, List<String> workspaceOptions, Map<String, String> env, NPath dir, boolean failFast, NExecutionType executionType, NRunAs runAs) {
        return new DefaultNArtifactExecutable(def, commandName, appArgs, executorOptions, workspaceOptions, env, dir, failFast, executionType, runAs, this);
    }

    public int ws_execId(NDefinition def, String commandName, String[] appArgs,
                         List<String> executorOptions,
                         List<String> workspaceOptions, Map<String, String> env, NPath dir, boolean failFast, boolean temporary,
                         NExecInput in,
                         NExecOutput out,
                         NExecOutput err,
                         NExecutionType executionType,
                         NRunAs runAs
    ) {
        NExecutorComponentAndContext e = ws_execId2(def, commandName, appArgs,
                executorOptions,
                workspaceOptions, env, dir, failFast, temporary,
                in,
                out,
                err,
                executionType,
                runAs);
        return e.component.exec(e.executionContext);
    }

    public static class NExecutorComponentAndContext {

        NExecutorComponent component;
        NExecutionContext executionContext;

        public NExecutorComponentAndContext(NExecutorComponent component, NExecutionContext executionContext) {
            this.component = component;
            this.executionContext = executionContext;
        }

        public NExecutorComponent getComponent() {
            return component;
        }

        public NExecutionContext getExecutionContext() {
            return executionContext;
        }
    }

    public NExecutorComponentAndContext ws_execId2(NDefinition def, String commandName, String[] appArgs,
                                                   List<String> executorOptions,
                                                   List<String> workspaceOptions, Map<String, String> env, NPath dir, boolean failFast, boolean temporary,
                                                   NExecInput in,
                                                   NExecOutput out,
                                                   NExecOutput err,
                                                   NExecutionType executionType,
                                                   NRunAs runAs
    ) {
        //TODO ! one of the sessions needs to be removed!
        NSession session = NSession.of();
        NSecurityManager.of().checkAllowed(NConstants.Permissions.EXEC, commandName);
        if (def != null && def.content().isPresent()) {
            NDescriptor descriptor = def.descriptor();
            if (!descriptor.isExecutable()) {
//                session.getTerminal().getErr().println(nutToRun.getId()+" is not executable... will perform extra checks.");
//                throw new NutsNotExecutableException(descriptor.getId());
            }
            NArtifactCall executorCall = descriptor.executor();
            NExecutorComponent execComponent = null;

            List<String> executorArgs = new ArrayList<>();

            if (executorCall != null) {
                NId eid = executorCall.id();
                if (eid != null) {
                    //process special executors
                    if (eid.groupId() == null) {
                        if (eid.artifactId().equals("nuts")) {
                            eid = eid.builder().groupId("net.thevpc.nuts").build();
                        } else if (eid.artifactId().equals("nsh")) {
                            eid = eid.builder().groupId("net.thevpc.nsh").build();
                        }
                    }
                    if (eid.groupId() != null) {
                        boolean installed = !temporary && def.installInformation().get().installStatus().isInstalled();
                        NSearch search = NSearch.of(eid).latest(true).distinct(true);
                        if (installed) {
                            search.fetchStrategy(NFetchStrategy.OFFLINE)
                                    .repositoryFilter(NRepositoryFilter.ofInstalledRepo())
                                    .definitionFilter(NDefinitionFilter.ofInstalled(true));
                        }
                        NId[] availableExecutors = search.getResultIds().jstream().limit(2).toArray(NId[]::new);
                        if (availableExecutors.length > 1) {
                            throw new NTooManyElementsException(NMsg.ofC("too many results for executor %s", eid));
                        } else if (availableExecutors.length == 1) {
                            execComponent = new ArtifactExecutorComponent(availableExecutors[0], installed);
                        } else {
                            // availableExecutors.length=0;
                            throw new NArtifactNotFoundException(eid, NMsg.ofC("executor not found %s", eid));
                        }
                    }
                }
            }
            if (execComponent == null) {
                execComponent = NExtensions.of().createSupported(NExecutorComponent.class, def).get();
            }
            if (executorCall != null) {
                for (String argument : executorCall.arguments()) {
                    executorArgs.add(StringPlaceHolderParser.replaceDollarPlaceHolders(argument,
                            def, NExecutionContextUtils.DEFINITION_PLACEHOLDER
                    ));
                }
            }
            NCmdLineUtils.OptionsAndArgs optionsAndArgs = NCmdLineUtils.parseOptionsFirst(executorArgs.toArray(new String[0]));

            executorArgs.clear();
            executorArgs.addAll(Arrays.asList(optionsAndArgs.getOptions()));
            executorArgs.addAll(executorOptions);
            executorArgs.addAll(Arrays.asList(optionsAndArgs.getArgs()));

            NExecutionContextBuilder ecb = NWorkspaceExt.of().createExecutionContext();
            NExecutionContext executionContext = ecb
                    .definition(def)
                    .arguments(appArgs)
                    .executorOptions(executorArgs.toArray(new String[0]))
                    .workspaceOptions(workspaceOptions)
                    .env(env)
                    .directory(dir)
                    .failFast(failFast)
                    .detach(isDetach())
                    .nohup(isNohup())
                    .temporary(temporary)
                    .executionType(executionType)
                    .runAs(runAs)
                    .commandName(commandName)
                    .sleepDuration(sleepDuration())
                    .in(in)
                    .out(out)
                    .err(err)
                    .dry(session.isDry())
                    .build();
            return new NExecutorComponentAndContext(execComponent, executionContext);
        }
        throw new NArtifactNotFoundException(def == null ? null : def.id().longId());
    }

    enum CmdKind {
        PATH,
        ID,
        KEYWORD,
    }

    public static CharacterizedExecFile characterizeForExec(NInputSource contentFile, List<String> execOptions) {
        String classifier = null;//TODO how to get classifier?
        CharacterizedExecFile c = new CharacterizedExecFile();
        try {
            c.setStreamOrPath(contentFile);
            c.setContentFile(CoreIOUtils.toPathInputSource(contentFile, c.getTemps(), true));
            Path fileSource = c.getContentFile();
            if (!Files.exists(fileSource)) {
                throw new NIllegalArgumentException(NMsg.ofC("file does not exists %s", fileSource));
            }
            if (Files.isDirectory(fileSource)) {
                Path ext = CoreNConfigFiles.readable(fileSource.resolve(NConstants.Files.DESCRIPTOR_FILE_NAME));
                if (Files.exists(ext)) {
                    c.setDescriptor(NDescriptorParser.of().parse(ext).get());
                } else {
                    c.setDescriptor(NDescriptorContentResolver.resolveNutsDescriptorFromFileContent(c.getContentFile(), execOptions));
                }
                if (c.getDescriptor() != null) {
                    if ("zip".equals(c.getDescriptor().packaging())) {
                        Path zipFilePath = NPath.of(fileSource + ".zip")
                                .toAbsolute().toPath().get();
                        ZipUtils.zip(fileSource.toString(), new ZipOptions(), zipFilePath.toString());
                        c.setContentFile(zipFilePath);
                        c.addTemp(zipFilePath);
                    } else {
                        throw new NIllegalArgumentException(NMsg.ofP("invalid nuts folder source. expected 'zip' ext in descriptor"));
                    }
                }
            } else if (Files.isRegularFile(fileSource)) {
                if (c.getContentFile().getFileName().toString().endsWith(NConstants.Files.DESCRIPTOR_FILE_NAME)
                        || c.getContentFile().getFileName().toString().endsWith(NConstants.Files.LEGACY_DESCRIPTOR_FILE_NAME)) {
                    try (InputStream in = Files.newInputStream(c.getContentFile())) {
                        c.setDescriptor(NDescriptorParser.of().parse(in).get());
                    }
                    c.setContentFile(null);
                    if (c.getStreamOrPath() instanceof NPath && ((NPath) c.getStreamOrPath()).isURL()) {
                        URLBuilder ub = new URLBuilder(((NPath) c.getStreamOrPath()).toURL().toString());
                        try {
                            c.setContentFile(CoreIOUtils.toPathInputSource(
                                    NPath.of(ub.resolveSibling(NWorkspace.of().getDefaultIdFilename(c.getDescriptor().id())).toURL()),
                                    c.getTemps(), true));
                        } catch (Exception ex) {
                            NLog.of(DefaultNExec.class).log(NMsg.ofC("unable to set content file : %s",ex).asError(ex).withIntent(NMsgIntent.INIT));
                        }
                    }
                    if (c.getContentFile() == null) {
                        for (NIdLocation location0 : c.getDescriptor().locations()) {
                            if (CoreFilterUtils.acceptClassifier(location0, classifier)) {
                                String location = location0.url();
                                if (NPath.of(location).isHttp()) {
                                    try {
                                        c.setContentFile(CoreIOUtils.toPathInputSource(
                                                NPath.of(CoreIOUtils.urlOf(location)),
                                                c.getTemps(), true));
                                    } catch (Exception ex) {
                                        NLog.of(DefaultNExec.class).log(NMsg.ofC("unable to set content file : %s",ex).asFinestFail(ex));
                                    }
                                } else {
                                    URLBuilder ub = new URLBuilder(((NPath) c.getStreamOrPath()).toURL().toString());
                                    try {
                                        c.setContentFile(CoreIOUtils.toPathInputSource(
                                                NPath.of(ub.resolveSibling(NWorkspace.of().getDefaultIdFilename(c.getDescriptor().id())).toURL()),
                                                c.getTemps(), true));
                                    } catch (Exception ex) {
                                        NLog.of(DefaultNExec.class).log(NMsg.ofC("unable to set content file : %s",ex).asFinestFail(ex));
                                    }
                                }
                                if (c.getContentFile() == null) {
                                    break;
                                }
                            }
                        }
                    }
                    if (c.getContentFile() == null) {
                        throw new NIllegalArgumentException(NMsg.ofC("unable to locale package for %s", c.getStreamOrPath()));
                    }
                } else {
                    c.setDescriptor(NDescriptorContentResolver.resolveNutsDescriptorFromFileContent(c.getContentFile(), execOptions));
                    if (c.getDescriptor() == null) {
                        CoreDigestHelper d = new CoreDigestHelper();
                        d.append(c.getContentFile());
                        String artifactId = d.getDigest();
                        c.setDescriptor(new DefaultNDescriptorBuilder()
                                .id("temp:" + artifactId + "#1.0")
                                .packaging(NIOUtils.getFileExtension(contentFile.metaData().name().orElse("")))
                                .build());
                    }
                }
            } else {
                throw new NIllegalArgumentException(NMsg.ofC("path does not denote a valid file or folder %s", c.getStreamOrPath()));
            }
        } catch (IOException | UncheckedIOException ex) {
            throw new NIOException(ex);
        }
        return c;
    }

    private RemoteInfo0 resolveRemoteInfo0() {
        NConnectionString connectionString = connectionString();
        if (!NBlankable.isBlank(connectionString)) {
            RemoteInfo0 ii = new RemoteInfo0();
            ii.commExec = NExtensionUtils.createNExecTargetSPI(connectionString);
            ii.in0 = CoreIOUtils.validateIn(in);
            ii.out0 = CoreIOUtils.validateOut(out);
            ii.err0 = CoreIOUtils.validateOut(err);
            return ii;
        }
        return null;
    }

    private static class RemoteInfo0 {

        NExecTargetSPI commExec;
        NExecInput in0;
        NExecOutput out0;
        NExecOutput err0;
    }
}
