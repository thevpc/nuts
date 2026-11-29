package net.thevpc.nuts.runtime.standalone.concurrent;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Encoding of the permits held on a bulkhead row: {@code permitId,node,acquiredAt,leaseUntil} entries
 * separated by {@code ;}. Plain text on purpose: every store (memory, JDBC json, anything) keeps a string.
 */
final class NBulkheadPermits {
    private NBulkheadPermits() {
    }

    static final class Holder {
        final String permitId;
        final String node;
        final long acquiredAt;
        long leaseUntil;

        Holder(String permitId, String node, long acquiredAt, long leaseUntil) {
            this.permitId = permitId;
            this.node = node;
            this.acquiredAt = acquiredAt;
            this.leaseUntil = leaseUntil;
        }
    }

    static List<Holder> parse(String s) {
        List<Holder> all = new ArrayList<>();
        if (s == null || s.isEmpty()) {
            return all;
        }
        for (String part : s.split(";")) {
            String[] f = part.split(",");
            if (f.length != 4) {
                continue; // a damaged entry frees a slot rather than wedging the bulkhead
            }
            try {
                all.add(new Holder(f[0], f[1], Long.parseLong(f[2]), Long.parseLong(f[3])));
            } catch (NumberFormatException e) {
                // skipped
            }
        }
        return all;
    }

    static String format(List<Holder> holders) {
        if (holders.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Holder h : holders) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(h.permitId).append(',').append(h.node).append(',').append(h.acquiredAt).append(',').append(h.leaseUntil);
        }
        return sb.toString();
    }

    static void dropExpired(List<Holder> holders, long now) {
        for (Iterator<Holder> it = holders.iterator(); it.hasNext(); ) {
            if (it.next().leaseUntil <= now) {
                it.remove();
            }
        }
    }

    static Holder find(List<Holder> holders, String permitId) {
        for (Holder h : holders) {
            if (h.permitId.equals(permitId)) {
                return h;
            }
        }
        return null;
    }

    static void remove(List<Holder> holders, String permitId) {
        for (Iterator<Holder> it = holders.iterator(); it.hasNext(); ) {
            if (it.next().permitId.equals(permitId)) {
                it.remove();
                return;
            }
        }
    }
}
