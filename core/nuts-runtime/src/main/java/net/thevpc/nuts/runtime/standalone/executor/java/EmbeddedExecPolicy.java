package net.thevpc.nuts.runtime.standalone.executor.java;

import net.thevpc.nuts.artifact.NId;
import net.thevpc.nuts.artifact.NVersion;
import net.thevpc.nuts.core.NRunAs;
import net.thevpc.nuts.core.NWorkspace;
import net.thevpc.nuts.runtime.standalone.util.CoreNUtils;
import net.thevpc.nuts.command.NExecutionContext;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NLiteral;

import java.util.List;

/**
 * Decides when {@code nuts <app>} runs the application inside the running JVM instead of spawning a second one.
 * <p>
 * Spawning costs a second JVM start and, for a Nuts application, a second full Nuts boot (measured on
 * {@code nuts nsh -c "echo hi"}: 1.8 s spawned, 1.0 s embedded) plus two live processes. It is only needed when
 * the application cannot share this JVM. The shortcut is deliberately narrow:
 * <ul>
 *     <li>only the command line entry point arms it (a one-shot workspace property): API callers and the
 *     nested executions an application starts keep the spawn default; an explicit {@code --spawn} or
 *     {@code --embedded} always wins because the property is only set when none was given;</li>
 *     <li>the application is a Nuts application built against the <b>same Nuts API version</b> as the running one
 *     (an older or newer API needs its own runtime);</li>
 *     <li>nothing asks for a particular JVM: no executor options, no JVM arguments, and the running JVM is at least
 *     as recent as the application requires;</li>
 *     <li>it runs as the current user.</li>
 * </ul>
 * Opt out with {@code -Dnuts.exec.auto-embedded=false} or the boot option {@code ---auto-embedded=false}.
 */
final class EmbeddedExecPolicy {
    /**
     * what the command line entry point lets the java executor do with a spawned application
     */
    enum Mode {
        /** run inside this JVM */
        EMBEDDED,
        /** start a separate process and leave it running (graphical or declared as detachable) */
        DETACH,
        /** the default: separate process, wait for it */
        SPAWN
    }

    static final String ARMED_PROPERTY = "nuts.exec.auto-embedded.armed";

    private EmbeddedExecPolicy() {
    }

    static boolean userAllows(NWorkspace ws) {
        if ("false".equalsIgnoreCase(System.getProperty("nuts.exec.auto-embedded"))) {
            return false;
        }
        try {
            NLiteral v = net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt.of(ws).getModel().bootModel
                    .getCustomBootOptions().get("---auto-embedded");
            return v == null || v.asBoolean().orElse(true);
        } catch (RuntimeException ex) {
            return true;
        }
    }

    /**
     * Consumes the one-shot arming and answers whether this execution may run embedded.
     */
    static Mode consumeAndDecide(NExecutionContext ctx, JavaExecutorOptions joptions) {
        NWorkspace ws = NWorkspace.of();
        if (!Boolean.TRUE.equals(ws.getProperty(ARMED_PROPERTY).orNull())) {
            return Mode.SPAWN;
        }
        ws.setProperty(ARMED_PROPERTY, null); // one shot: nested executions are not affected
        if (canEmbed(ws, ctx, joptions)) {
            return Mode.EMBEDDED;
        }
        return autoDetach(ws, ctx, joptions) ? Mode.DETACH : Mode.SPAWN;
    }

    /**
     * Detached automatically only where waiting is pointless and the terminal is not needed: a console-less
     * {@code javaw} launch, or an application whose descriptor declares the property {@code nuts.exec.detach=true}
     * (graphical applications, servers). Never when any stream is redirected or grabbed, and never for API callers
     * (this is only reached from the command line entry point). {@code ---detach=false} switches it off.
     */
    private static boolean autoDetach(NWorkspace ws, NExecutionContext ctx, JavaExecutorOptions joptions) {
        try {
            NLiteral off = net.thevpc.nuts.runtime.standalone.workspace.NWorkspaceExt.of(ws).getModel().bootModel
                    .getCustomBootOptions().get("---detach");
            if (off != null && !off.asBoolean().orElse(true)) {
                return false;
            }
            if (ctx.isDry() || !userAllows(ws)) {
                return false;
            }
            if (!inherits(ctx)) {
                return false;
            }
            if (joptions.isJavaw()) {
                return true;
            }
            return ctx.definition().descriptor().getProperty("nuts.exec.detach")
                    .map(x -> x.value() != null && x.value().asBoolean().orElse(false)).orElse(false);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static boolean inherits(NExecutionContext ctx) {
        return ctx.in() != null && ctx.in().type() == net.thevpc.nuts.io.NRedirectType.INHERIT
                && ctx.out() != null && ctx.out().type() == net.thevpc.nuts.io.NRedirectType.INHERIT
                && ctx.err() != null && ctx.err().type() == net.thevpc.nuts.io.NRedirectType.INHERIT;
    }

    private static boolean canEmbed(NWorkspace ws, NExecutionContext ctx, JavaExecutorOptions joptions) {
        try {
            if (!userAllows(ws) || ctx.isDry()) {
                return false;
            }
            NRunAs runAs = ctx.runAs();
            if (runAs != null && !runAs.equals(NRunAs.currentUser())) {
                return false;
            }
            if (!ctx.executorOptions().isEmpty() || !joptions.getJvmArgs().isEmpty()) {
                return false;
            }
            // the application must have been built against this very Nuts API
            NVersion appApi = null;
            for (NId d : CoreNUtils.resolveNutsApiIdsFromDefinition(ctx.definition())) {
                if (d.version() != null) {
                    appApi = d.version();
                    break;
                }
            }
            NVersion running = ws.apiId().version();
            if (appApi == null || running == null || appApi.compareTo(running) != 0) {
                return false;
            }
            // the running JVM must be able to run it
            String required = joptions.getJavaVersion();
            if (!NBlankable.isBlank(required)) {
                NVersion cur = NVersion.get(System.getProperty("java.specification.version")).orNull();
                if (cur == null || NVersion.get(required).get().compareTo(cur) > 0) {
                    return false;
                }
            }
            List<String> extra = joptions.getExtraNutsOptions();
            return extra == null || extra.isEmpty();
        } catch (RuntimeException ex) {
            return false; // anything unexpected: keep the proven behaviour
        }
    }
}
