package net.thevpc.nuts.platform;

import java.util.Objects;

/**
 * NRam class.
 *
 * @author thevpc
 * @since 0.8.0
 */
public class NRam {
    private final String name;
    private final long total;
    private final long used;
    private final long free;
    private final long available;
    private final long cached;
    private final long buffers;
    private final long swapTotal;
    private final long swapUsed;
    private final long swapFree;

    /**
     * N ram.
     *
     * @param name name
     * @param total total
     * @param used used
     * @param free free
     * @return n ram result
     */
    public NRam(String name, long total, long used, long free) {
        this(name, total, used, free, free, 0, 0, 0, 0, 0);
    }

    public NRam(String name, long total, long used, long free, long available,
                long cached, long buffers, long swapTotal, long swapUsed, long swapFree) {
        this.name = name;
        this.total = total;
        this.used = used;
        this.free = free;
        this.available = available;
        this.cached = cached;
        this.buffers = buffers;
        this.swapTotal = swapTotal;
        this.swapUsed = swapUsed;
        this.swapFree = swapFree;
    }

    /**
     * Name.
     *
     * @return name result
     */
    public String name() {
        return name;
    }

    /**
     * Converts to al.
     *
     * @return total result
     */
    public long total() {
        return total;
    }

    /**
     * Used.
     *
     * @return used result
     */
    public long used() {
        return used;
    }

    /**
     * Free.
     *
     * @return free result
     */
    public long free() {
        return free;
    }

    public long available() {
        return available;
    }

    public long cached() {
        return cached;
    }

    public long buffers() {
        return buffers;
    }

    public long swapTotal() {
        return swapTotal;
    }

    public long swapUsed() {
        return swapUsed;
    }

    public long swapFree() {
        return swapFree;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        NRam nRam = (NRam) o;
        return total == nRam.total && used == nRam.used && free == nRam.free
                && available == nRam.available && cached == nRam.cached && buffers == nRam.buffers
                && swapTotal == nRam.swapTotal && swapUsed == nRam.swapUsed && swapFree == nRam.swapFree
                && Objects.equals(name, nRam.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, total, used, free, available, cached, buffers, swapTotal, swapUsed, swapFree);
    }
}
