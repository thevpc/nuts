/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.remote.ssh.artifact;

import net.thevpc.nuts.artifact.NDefinition;
import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.boot.NBootCompleteRequest;
import net.thevpc.nuts.cmdline.NCmdLine;

import net.thevpc.nuts.command.NExec;
import net.thevpc.nuts.platform.NEnv;
import net.thevpc.nuts.spi.NExecTargetSPI;
import net.thevpc.nuts.command.NExecutableType;
import net.thevpc.nuts.command.NExecutionType;
import net.thevpc.nuts.command.NExecutionException;
import net.thevpc.nuts.io.NExecInput;
import net.thevpc.nuts.io.NExecOutput;
import net.thevpc.nuts.runtime.standalone.executor.AbstractSyncIProcessExecHelper;
import net.thevpc.nuts.net.NConnectionString;
import net.thevpc.nuts.collections.NCollections;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.AbstractNExecutableInformationExt;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.DefaultNExecTargetCommandContext;
import net.thevpc.nuts.text.NText;
import net.thevpc.nuts.text.NTextStyle;
import net.thevpc.nuts.text.NMsg;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.thevpc.nuts.runtime.standalone.executor.java.JavaExecutorOptions;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.exec.remote.NRemoteExecutionUtils;
import net.thevpc.nuts.log.NLog;

/**
 * @author thevpc
 */
public class DefaultSpawnExecutableNutsRemote extends AbstractNExecutableInformationExt {

    NDefinition def;
    String[] cmd;
    // effective cmd (incudes def)
    String[] ecmd;
    NConnectionString connectionString;
    private NExecTargetSPI commExec;
    NExecInput in;
    NExecOutput out;
    NExecOutput err;


    public DefaultSpawnExecutableNutsRemote(NExecTargetSPI commExec, NDefinition def, String name, String value, String[] cmd,
                                            List<String> executorOptions, NExec execCommand,
                                            NExecInput in,
                                            NExecOutput out,
                                            NExecOutput err

    ) {
        super(name,
                value==null?NCmdLine.of(cmd).toString():value,
                NExecutableType.SYSTEM, execCommand);
        this.def = def;
        this.in = in;
        this.out = out;
        this.err = err;
        this.cmd = cmd;
        List<String> ecmdList = new ArrayList<>();
        if (def != null) {
            ecmdList.add(def.id().toString());
        }
        ecmdList.addAll(Arrays.asList(cmd));
        ecmd = ecmdList.toArray(new String[0]);
        this.executorOptions = NCollections.nonNullList(executorOptions);
        this.commExec = commExec;
        NCmdLine.of(this.executorOptions).matcher()
                .when("--show-command").asFlag(a->this.showCommand = (a.booleanValue()))
                .when("--nuts-exec-mode").asFlag(a->this.completeRequest = NBootCompleteRequest.parseOrNull(a.stringValue()))
                .whenAny().skip()
                .requireAll();
    }

    @Override
    public NId id() {
        return def.id();
    }

    private AbstractSyncIProcessExecHelper resolveExecHelper() {
        return new AbstractSyncIProcessExecHelper() {
            @Override
            public int exec() {
                String[] remoteCmdArgs = ecmd;
                if (def != null) {
                    try {
                        NConnectionString cs = getExecCommand().connectionString();
                        JavaExecutorOptions jopts = new JavaExecutorOptions(
                                def,
                                false,
                                Arrays.asList(cmd),
                                executorOptions,
                                null,
                                cs == null ? null : net.thevpc.nuts.platform.NEnv.of(cs)
                        );
                        String remoteJava = NRemoteExecutionUtils.ensureRemoteJava(cs, jopts.getJavaVersion());
                        String remoteHome = "";
                        try {
                            remoteHome = NEnv.of(cs).userHome();
                        } catch (Throwable ignored) {
                        }
                        String remoteCacheDir = (remoteHome == null || remoteHome.trim().isEmpty()
                                ? "/tmp" : remoteHome.replaceAll("/+$", ""))
                                + "/.cache/nuts/exec/jars";
                        List<String> remoteCP = NRemoteExecutionUtils.transferClasspaths(cs, jopts.getResolvedCP(), remoteCacheDir);

                        List<String> rcmd = new ArrayList<>();
                        rcmd.add(remoteJava);
                        rcmd.addAll(jopts.getJvmArgs());
                        if (jopts.isJava9()) {
                            for (String mod : jopts.getJ9_addModules()) {
                                rcmd.add("--add-modules");
                                rcmd.add(mod);
                            }
                        }
                        if (!remoteCP.isEmpty()) {
                            rcmd.add("-cp");
                            rcmd.add(String.join(":", remoteCP));
                        }
                        if (jopts.getMainClass() != null) {
                            rcmd.add(jopts.getMainClass());
                        } else if (jopts.isJar() && !remoteCP.isEmpty()) {
                            rcmd.add("-jar");
                            rcmd.add(remoteCP.get(0));
                        }
                        rcmd.addAll(jopts.getAppArgs());
                        remoteCmdArgs = rcmd.toArray(new String[0]);
                    } catch (Exception ex) {
                        NLog.of(DefaultSpawnExecutableNutsRemote.class).error(
                                NMsg.ofC("remote java execution fallback: %s", ex));
                        remoteCmdArgs = ecmd;
                    }
                }
                return runOnce(remoteCmdArgs);
            }
        };
    }


    private int runOnce(String[] cmd) {
        // The command array is already resolved for the remote host (absolute
        // remote java path + remote classpath/args). Execute it as a system
        // command so the SSH target SPI does not try to wrap it in a remote
        // Nuts launcher a second time.
        NExec sysExec = getExecCommand().executionType(NExecutionType.SYSTEM);
        try (DefaultNExecTargetCommandContext d = new DefaultNExecTargetCommandContext(
                sysExec.connectionString(),
                cmd,
                in,
                out,
                err,
                sysExec
        )) {
            return commExec.exec(d);
        } catch (IOException ex) {
            throw new NExecutionException(NMsg.ofC("command failed :%s", ex), ex);
        }
    }


    @Override
    public int execute() {
        if(completeRequest!=null){
            return 0;
        }
        return resolveExecHelper().exec();
    }


    @Override
    public NText helpText() {
        switch (NEnv.of().osFamily()) {
            case WINDOWS: {
                return NText.ofStyled(
                        "No help available. Try " + name() + " /help",
                        NTextStyle.error()
                );
            }
            default: {
                return
                        NText.ofStyled(
                                "No help available. Try 'man " + name() + "' or '" + name() + " --help'",
                                NTextStyle.error()
                        );
            }
        }
    }

    @Override
    public String toString() {
        return getExecCommand().runAs() + " " + NCmdLine.of(ecmd);
    }

}
