package net.thevpc.nuts.runtime.standalone.concurrent;

import java.util.UUID;

/**
 * Execution lease written through compare-and-save on the tools that execute work
 * (once value, cached value refresh, retry call, saga): exactly one owner at a time, and a
 * crashed owner's lease can be taken over once it expires. Assumes NTP-synchronised clocks
 * between nodes (the deadline is absolute epoch millis).
 */
final class NExecutionLease {
    /**
     * default lease; it is extended on every state write of the owner
     */
    static final long DEFAULT_LEASE_MS = 5 * 60_000L;
    /**
     * pause between two polls while waiting for another owner
     */
    static final long POLL_MS = 20;

    private NExecutionLease() {
    }

    static String newOwnerId() {
        return UUID.randomUUID().toString();
    }

    /**
     * @return true when someone else holds a live lease
     */
    static boolean heldByOther(String owner, long leaseUntil, String me, long now) {
        return owner != null && !owner.equals(me) && leaseUntil > now;
    }

    static void pause() {
        try {
            Thread.sleep(POLL_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new net.thevpc.nuts.concurrent.NInterruptedException(e);
        }
    }
}
