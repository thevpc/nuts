package net.thevpc.nuts.runtime.standalone.executor.java;

import net.thevpc.nuts.artifact.NDefinition;
import net.thevpc.nuts.command.NExecutionContext;
import net.thevpc.nuts.io.NPrintStream;
import net.thevpc.nuts.runtime.standalone.executor.AbstractSyncIProcessExecHelper;
import net.thevpc.nuts.runtime.standalone.executor.system.ProcessExecHelper;
import net.thevpc.nuts.runtime.standalone.util.CoreNUtils;
import net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.recom.NRecommendationPhase;
import net.thevpc.nuts.runtime.standalone.workspace.cmd.recom.RequestQueryInfo;
import net.thevpc.nuts.text.NText;
import net.thevpc.nuts.text.NTextStyle;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.text.NMsg;

import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Future;

class JavaProcessExecHelper extends AbstractSyncIProcessExecHelper {

    private final List<NText> xargs;
    private final JavaExecutorOptions joptions;
    private final NExecutionContext executionContext;
    private final NDefinition def;
    private final List<String> args;
    private final HashMap<String, String> osEnv;
    private boolean autoDetach;

    public JavaProcessExecHelper(List<NText> xargs, JavaExecutorOptions joptions, NExecutionContext executionContext, NDefinition def, List<String> args, HashMap<String, String> osEnv) {
        super();
        this.xargs = xargs;
        this.joptions = joptions;
        this.executionContext = executionContext;
        this.def = def;
        this.args = args;
        this.osEnv = osEnv;
    }

    JavaProcessExecHelper autoDetach(boolean autoDetach) {
        this.autoDetach = autoDetach;
        return this;
    }

    @Override
    public int exec() {
        if (executionContext.isDry()) {
            NPrintStream out = executionContext.session().out();
            out.println("[dry] ==[nuts-exec]== ");
            for (int i = 0; i < xargs.size(); i++) {
                NText xarg = xargs.get(i);
                out.println("\t\t " + xarg);
            }
            String directory = NBlankable.isBlank(joptions.getDir()) ? null : joptions.getDir().toAbsolute().toString();
            return ProcessExecHelper.ofDefinition(def,
                    args.toArray(new String[0]), osEnv, directory,
                    joptions.isShowCommand(), executionContext.isFailFast(),
                    executionContext.sleepDuration(),
                    executionContext.in(),
                    executionContext.out(),
                    executionContext.err(),
                    executionContext.runAs(),
                    executionContext.executorOptions().toArray(new String[0]),
                    executionContext.isDry(),xargs
            ).exec();
        }
        return preExec().detach(executionContext.isDetach() || autoDetach)
                .nohup(executionContext.isNohup()).exec();
    }

    private ProcessExecHelper preExec() {
        if (joptions.isShowCommand() || CoreNUtils.isShowCommand()) {
            NPrintStream out = executionContext.session().out();
            out.println(NMsg.ofC("%s ", NText.ofStyled("nuts-exec", NTextStyle.primary1())));
            for (int i = 0; i < xargs.size(); i++) {
                NText xarg = xargs.get(i);
                out.println(NMsg.ofC("\t\t %s", xarg));
            }
        }
        String directory = NBlankable.isBlank(joptions.getDir()) ? null : joptions.getDir().toAbsolute().toString();
        // the recommendation request is kept, but never blocks the launch on a network round trip; the answer
        // (the future) is available to a feature that wants to show it
        NWorkspaceExt.of().getModel().recomm.requestRecommendationsAsync(new RequestQueryInfo(def.id().toString(), ""), NRecommendationPhase.EXEC, false);
        return ProcessExecHelper.ofDefinition(def,
                args.toArray(new String[0]), osEnv, directory,
                joptions.isShowCommand(),
                executionContext.isFailFast(),
                executionContext.sleepDuration(),
                executionContext.in(),
                executionContext.out(),
                executionContext.err(),
                executionContext.runAs(),
                executionContext.executorOptions().toArray(new String[0]),
                executionContext.isDry(),xargs
        );
    }

    @Override
    public Future<Integer> execAsync() {
        return preExec().execAsync();
    }
}
