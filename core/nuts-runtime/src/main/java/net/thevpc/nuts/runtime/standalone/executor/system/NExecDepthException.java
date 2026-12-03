package net.thevpc.nuts.runtime.standalone.executor.system;

/**
 * Raised, before the child is created, when a process chain has re-entered itself more than
 * {@code NUTS_EXEC_MAX_DEPTH} times.
 *
 * @see NExecDepth
 */
public class NExecDepthException extends RuntimeException {

    private final int depth;
    private final int maxDepth;

    public NExecDepthException(int depth, int maxDepth) {
        super("process depth " + depth + " exceeds the maximum of " + maxDepth);
        this.depth = depth;
        this.maxDepth = maxDepth;
    }

    /** the depth the child would have been launched with */
    public int getDepth() {
        return depth;
    }

    /** the ceiling of the chain */
    public int getMaxDepth() {
        return maxDepth;
    }
}
