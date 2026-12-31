package net.thevpc.nuts.runtime.standalone.executor.system;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.artifact.NDefinition;
import net.thevpc.nuts.artifact.NDependencyFilter;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.cmdline.NCmdLine;


import net.thevpc.nuts.command.NExecutionException;
import net.thevpc.nuts.command.NFetch;
import net.thevpc.nuts.command.NFetchStrategy;
import net.thevpc.nuts.command.NInstallInformation;
import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.core.NRunAs;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.platform.NShellFamily;
import net.thevpc.nuts.io.*;
import net.thevpc.nuts.runtime.standalone.executor.AbstractSyncIProcessExecHelper;
import net.thevpc.nuts.runtime.standalone.io.util.CoreIOUtils;
import net.thevpc.nuts.runtime.standalone.util.CoreNUtils;
import net.thevpc.nuts.runtime.standalone.util.jclass.NJavaSdkUtils;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceUtils;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.recom.NRecommendationPhase;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.recom.RequestQueryInfo;
import net.thevpc.nuts.runtime.standalone.xtra.expr.StringPlaceHolderParser;
import net.thevpc.nuts.text.NTerminalCmd;
import net.thevpc.nuts.text.NText;
import net.thevpc.nuts.text.NTextStyle;
import net.thevpc.nuts.log.NLog;
import net.thevpc.nuts.log.NMsgIntent;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NOptional;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NStringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.*;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.function.Function;
import java.util.logging.Level;

public class ProcessExecHelper extends AbstractSyncIProcessExecHelper {

    private NDefinition definition;
    private ProcessBuilder2 pb;
    private NPrintStream trace;
    private NExecInput in;
    private NExecOutput out;
    private NExecOutput err;
    private boolean dry;
    private boolean showCommand;
    private List<NText> xargs;

    public ProcessExecHelper(NDefinition definition, ProcessBuilder2 pb, NPrintStream trace, NExecInput in, NExecOutput out, NExecOutput err, boolean dry,boolean showCommand,List<NText> xargs) {
        super();
        this.pb = pb;
        this.trace = trace;
        this.definition = definition;
        this.in = in;
        this.out = out;
        this.err = err;
        this.dry = dry;
        this.showCommand = showCommand;
        this.xargs = xargs;
    }

    public static ProcessExecHelper ofArgs(NDefinition definition, String[] args, Map<String, String> env, Path directory,
                                           boolean showCommand, boolean failFast, NDuration sleep,
                                           NExecInput in, NExecOutput out, NExecOutput err,
                                           NRunAs runAs, String[] executorOptions,
                                           boolean dry,List<NText> xargs) {
        List<String> newCommands = NSysExecUtils.buildEffectiveCommandLocal(args, runAs, executorOptions);
        ProcessBuilder2 pb = new ProcessBuilder2();
        pb.setCommand(newCommands)
                .setEnv(env)
                .setDirectory(directory == null ? null : directory.toFile())
                .setSleepDuration(sleep)
                .failFast(failFast);
        pb.setIn(CoreIOUtils.validateIn(in));
        pb.setOut(CoreIOUtils.validateOut(out));
        pb.setErr(CoreIOUtils.validateErr(err));
        NLog _LL = NLog.of(NWorkspaceUtils.class);
        if (_LL.isLoggable(Level.FINEST)) {
            _LL.log(
                    NMsg.ofC("[exec] %s",
                            NText.ofCode("system",
                                    pb.getCommandString()
                            )).asFinest().withIntent(NMsgIntent.START));
        }
        if (showCommand || CoreNUtils.isShowCommand()) {
            if (NOut.terminalMode() == NTerminalMode.FORMATTED) {
                NOut.print(NMsg.ofC("%s ", NText.ofStyled("[exec]", NTextStyle.primary4())));
                NOut.println(NText.ofCode("system", pb.getCommandString()));
            } else {
                NOut.print("exec ");
                NOut.println(NMsg.ofP(pb.getCommandString()));
            }
        }
        return new ProcessExecHelper(definition, pb, NSession.of().out(), in, out, err, dry,showCommand,xargs);
    }

    public static ProcessExecHelper ofDefinition(NDefinition nutMainFile,
                                                 String[] args, Map<String, String> env, String directory, boolean showCommand, boolean failFast, NDuration sleep,
                                                 NExecInput in, NExecOutput out, NExecOutput err,
                                                 NRunAs runAs,
                                                 String[] executorOptions,
                                                 boolean dry,
                                                 List<NText> xargs
    ) throws NExecutionException {
        NId id = nutMainFile.id();
        Path installerFile = nutMainFile.content().flatMap(NPath::toPath).orNull();
        NInstallInformation installInfo = nutMainFile.installInformation().get();
        boolean installed = installInfo.installStatus().isInstalled();
        NPath storeFolder = installInfo.installFolder();
        HashMap<String, String> map = new HashMap<>();
        HashMap<String, String> envmap = new HashMap<>();
        NPath nutsJarFile = installed
                ? NOptional.of(Nuts.class.getProtectionDomain()).then(domain -> domain.getCodeSource())
                        .then(CodeSource::getLocation).map(NPath::of).filter(NPath::isLocal)
                        .filter(NPath::isRegularFile).orNull()
                : NFetch.ofNutsApi().dependencyFilter(NDependencyFilter.ofRunnable()).getResultPath();
        if (installed && nutsJarFile == null) {
            nutsJarFile = NFetch.ofNutsApi().fetchStrategy(NFetchStrategy.OFFLINE).failFast(false).getResultPath();
        }
        if (nutsJarFile != null) {
            map.put("nuts.jar", nutsJarFile.normalize().toString());
        }
        map.put("nuts.artifact", id.toString());
        map.put("nuts.file", nutMainFile.content().flatMap(NPath::toPath).map(Object::toString).orNull());
        NJavaSdkUtils java = NJavaSdkUtils.of();
        String defaultJavaCommand = java.resolveJavaCommandByVersion("", false, false, !installed, !installed, null)
                .orElseGet(() -> installed ? java.resolveJavaCommandByVersion("current", false, false, false, false, null).orNull() : null);
        if (defaultJavaCommand == null) {
            throw new NExecutionException(NMsg.ofP("no java version was found"), NExecutionException.ERROR_1);
        }
        map.put("nuts.java", defaultJavaCommand);
        if (map.containsKey("nuts.jar")) {
            map.put("nuts.cmd", map.get("nuts.java") + " -jar " + map.get("nuts.jar"));
        }
        map.put("nuts.workspace", NWorkspace.of().workspaceLocation().toString());
        if (installerFile != null) {
            map.put("nuts.installer", installerFile.toString());
        }
        if (storeFolder == null && installerFile != null) {
            map.put("nuts.store", installerFile.getParent().toString());
        } else if (storeFolder != null) {
            map.put("nuts.store", storeFolder.toString());
        }
        if (env != null) {
            map.putAll(env);
        }
        Function<String, String> mapper = new Function<String, String>() {
            @Override
            public String apply(String skey) {
                if (skey.equals("java") || skey.startsWith("java#")) {
                    String javaVer = skey.equals("java") ? "" : skey.substring(5);
                    if (NBlankable.isBlank(javaVer)) {
                        return defaultJavaCommand;
                    }
                    String s = NJavaSdkUtils.of().resolveJavaCommandByVersion(javaVer, false, false, true, !installed, null).orNull();
                    if (s == null) {
                        throw new NExecutionException(NMsg.ofC("no java version %s was found", javaVer), NExecutionException.ERROR_1);
                    }
                    return s;
                } else if (skey.equals("javaw") || skey.startsWith("javaw#")) {
                    String javaVer = skey.equals("javaw") ? "" : skey.substring(6);
                    if (NBlankable.isBlank(javaVer)) {
                        return defaultJavaCommand;
                    }
                    String s = NJavaSdkUtils.of().resolveJavaCommandByVersion(javaVer, true, false, true, !installed, null).orNull();
                    if (s == null) {
                        throw new NExecutionException(NMsg.ofC("no java version %s was found", javaVer), NExecutionException.ERROR_1);
                    }
                    return s;
                } else if (
                        skey.equals(NConstants.Ids.NUTS_API_ARTIFACT_ID)
                        || skey.equals(NConstants.Ids.NUTS_APP_ARTIFACT_ID)
                ) {
                    NFetch fetch = NFetch.ofNutsApp().dependencyFilter(NDependencyFilter.ofRunnable());
                    if (installed) {
                        fetch.fetchStrategy(NFetchStrategy.OFFLINE);
                    }
                    NPath launcher = fetch.getResultPath();
                    if (launcher != null) {
                        return "<::expand::> " + apply("java") + " -jar " + launcher;
                    }
                    return null;
                }
                return map.get(skey);
            }
        };
        for (Map.Entry<String, String> e : map.entrySet()) {
            String k = e.getKey();
            if (!NBlankable.isBlank(k)) {
                k = k.replace('.', '_').toUpperCase();
                if (!NBlankable.isBlank(e.getValue())) {
                    envmap.put(k, e.getValue());
                }
            }
        }
        List<String> args2 = new ArrayList<>();
        for (String arg : args) {
            String s = NStringUtils.strip(StringPlaceHolderParser.replaceDollarPlaceHolders(arg, mapper));
            if (s.startsWith("<::expand::>")) {
                Collections.addAll(args2, NCmdLine.of(s, NShellFamily.BASH).expandSimpleOptions(false).toStringArray());
            } else {
                args2.add(s);
            }
        }
        args = args2.toArray(new String[0]);

        Path wsLocation = NWorkspace.of().workspaceLocation().toPath().get();
        Path path = wsLocation.resolve(args[0]).normalize();
        if (Files.exists(path)) {
            NPath.of(path).addPermissions(NPathPermission.CAN_EXECUTE);
        }
        Path pdirectory = null;
        if (NBlankable.isBlank(directory)) {
            pdirectory = wsLocation;
        } else {
            pdirectory = wsLocation.resolve(directory);
        }
        return ofArgs(nutMainFile, args, envmap, pdirectory, showCommand, failFast,
                sleep,
                in, out, err,
                runAs,
                executorOptions,
                dry,xargs);
    }

    private boolean detach;
    private boolean nohup;

    /**
     * Start the process and return at once instead of waiting for it (see {@code NExec.detach}).
     *
     * @param detach true to leave the process running
     * @return this
     */
    public ProcessExecHelper detach(boolean detach) {
        this.detach = detach;
        return this;
    }

    /**
     * Start like {@code nohup ... &}: detached, stdio discarded and ignoring SIGHUP so the child
     * survives terminal close/logout. Implies detach.
     *
     * @param nohup true to enable nohup mode
     * @return this
     */
    public ProcessExecHelper nohup(boolean nohup) {
        this.nohup = nohup;
        return this;
    }

    /**
     * a detached process outlives this one, so it can only use the real terminal/files of this process: a stream
     * that this process would have to serve (grab, pipe, redirected through the session) dies with it
     */
    private void requireDetachable() {
        boolean ok = in != null && in.type() == NRedirectType.INHERIT
                && out != null && out.type() == NRedirectType.INHERIT
                && err != null && err.type() == NRedirectType.INHERIT;
        if (!ok) {
            throw new NExecutionException(NMsg.ofP("detach cannot be combined with redirected, grabbed or piped input/output/error: "
                    + "the started process would lose them when this process exits"), NExecutionException.ERROR_1);
        }
    }

    public int exec() {
        if (showCommand || CoreNUtils.isShowCommand()) {
            if(!xargs.isEmpty()) {
                trace.println(NMsg.ofC("%s ", NText.ofStyled("nuts-exec", NTextStyle.primary1())));
                for (int i = 0; i < xargs.size(); i++) {
                    NText xarg = xargs.get(i);
                    trace.println(NMsg.ofC("\t\t %s", xarg));
                }
            }
            if(!pb.getCommand().isEmpty()) {
                trace.println(NMsg.ofC("%s ", NText.ofStyled(pb.getCommand().get(0), NTextStyle.primary1())));
                for (int i = 1; i < pb.getCommand().size(); i++) {
                    String xarg = pb.getCommand().get(i);
                    trace.println(NMsg.ofC("\t\t %s", xarg));
                }
            }
        }
        NSession session = NSession.of();
        if (session.isDry()) {
            if (trace.terminalMode() == NTerminalMode.FORMATTED) {
                trace.print("[dry] ==[exec]== ");
                trace.println(pb.getFormattedCommandString());
            } else {
                trace.print("[dry] exec ");
                trace.println(NMsg.ofP(pb.getCommandString()));
            }
            return NExecutionException.SUCCESS;
        } else {
            try {
                if (trace != null) {
                    trace.flush();//.run(NutsTerminalCommand.MOVE_LINE_START);
                }
                boolean background = detach || nohup;
                if (background) {
                    requireDetachable();
                }
                pb.setDetach(detach);
                pb.setNohup(nohup);
                ProcessBuilder2 p = pb.start();
                if (background) {
                    // detached: child no longer depends on this process; nohup: additionally ignores HUP
                    return NExecutionException.SUCCESS;
                }
                return waitResult(p);
            } catch (IOException ex) {
                throw new NIOException(ex);
            }
        }
    }

    public Future<Integer> execAsync() {
        try {
            if (trace != null) {
                trace.run(NTerminalCmd.MOVE_LINE_START);
            }
            ProcessBuilder2 p = pb.start();
            return new FutureTask<Integer>(() -> waitResult(p));
        } catch (IOException ex) {
            throw new NIOException(ex);
        }
    }

    private int waitResult(ProcessBuilder2 p) {
        Exception err = null;
        try {
            int a = p.waitFor().getResult();
            if (a != 0) {
                err = new NExecutionException(NMsg.ofC("process returned error code %s", a), err);
            }
            return a;
        } catch (Exception ex) {
            err = ex;
            if (ex instanceof RuntimeException) {
                throw (RuntimeException) err;
            }
            throw new NExecutionException(NMsg.ofP("error executing process"), err);
        } finally {
            if (err != null) {
                if (definition != null) {
                    NWorkspaceExt.of().getModel().recomm.trackRecommendationsAsync(new RequestQueryInfo(definition.id().toString(), err), NRecommendationPhase.EXEC, false);
                }
            }
        }
    }
}
