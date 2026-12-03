package net.thevpc.nuts.runtime.standalone.executor.system;

import net.thevpc.nuts.core.NConstants;
import net.thevpc.nuts.platform.NEnv;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.util.NLiteral;

import java.util.Map;

/**
 * Counts the re-entries of the current process chain.
 * <p>
 * A command name resolves to a system command when it is not an installed nuts command (see
 * {@code DefaultNExec}). A launcher that carries the same name as the command it launches is
 * therefore executed by nuts, launches nuts again, and so on : measured on a {@code nops} script
 * calling {@code nuts -Ny nops}, 400+ nested JVMs were created before the machine ran out of
 * memory. This counter makes such a chain stop at {@link #DEFAULT_MAX_DEPTH} spawns.
 * <p>
 * The counter travels in the <b>environment</b> ({@code NUTS_EXEC_DEPTH}) and not as a {@code -D}
 * system property : a child may be a shell script that re-launches nuts, and the environment is
 * the only thing such a child forwards. Values are read through {@link NEnv}, the environment of
 * the running executor, so an embedded application sees the environment of its host.
 *
 * @since 1.2
 */
public final class NExecDepth {

    /** maximum number of nested spawns when {@code NUTS_EXEC_MAX_DEPTH} is not set */
    public static final int DEFAULT_MAX_DEPTH = 24;

    /** no configuration can raise the ceiling above this */
    public static final int HARD_MAX_DEPTH = 64;

    private NExecDepth() {
    }

    /**
     * depth this process was launched with, {@code -1} for the first process of a chain.
     */
    public static int currentDepth() {
        return toInt(value(NConstants.Env.NUTS_EXEC_DEPTH), -1);
    }

    /**
     * ceiling of the current process chain.
     */
    public static int maxDepth() {
        return sanitizeMaxDepth(toInt(value(NConstants.Env.NUTS_EXEC_MAX_DEPTH), -1));
    }

    /**
     * normalises a configured ceiling : a blank, zero or negative value means "the default", and
     * nothing may exceed {@link #HARD_MAX_DEPTH}.
     */
    public static int sanitizeMaxDepth(int max) {
        if (max <= 0) {
            return DEFAULT_MAX_DEPTH;
        }
        if (max > HARD_MAX_DEPTH) {
            return HARD_MAX_DEPTH;
        }
        return max;
    }

    /**
     * the depth to declare to a child, one more than its parent.
     *
     * @throws NExecDepthException when the chain already reached its ceiling, i.e. before the child
     *                             is created
     */
    public static int nextDepth(int currentDepth, int maxDepth) {
        int depth = currentDepth + 1;
        if (depth > maxDepth) {
            throw new NExecDepthException(depth, maxDepth);
        }
        return depth;
    }

    /**
     * stamps the environment of a child with its depth and the ceiling it must honour, so that
     * whatever the child is (a JVM, a shell script, a wrapper re-entering nuts) the next spawn of
     * the chain knows where it stands.
     *
     * @param childEnv the environment handed to the child, modified in place
     */
    public static Map<String, String> applyTo(Map<String, String> childEnv) {
        int max = maxDepth();
        int depth = nextDepth(currentDepth(), max);
        childEnv.put(NConstants.Env.NUTS_EXEC_DEPTH, String.valueOf(depth));
        childEnv.put(NConstants.Env.NUTS_EXEC_MAX_DEPTH, String.valueOf(max));
        return childEnv;
    }

    private static int toInt(String value, int defaultValue) {
        return value == null ? defaultValue : NLiteral.of(value).asInt().orElse(defaultValue);
    }

    /**
     * the value of an environment variable, as the running executor sees it.
     */
    private static String value(String name) {
        String v = NEnv.of().getEnv(name).orNull();
        return NBlankable.isBlank(v) ? null : v;
    }
}
