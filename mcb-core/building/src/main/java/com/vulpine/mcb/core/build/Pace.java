package com.vulpine.mcb.core.build;

/**
 * How often a body may think. A decision that searched much is paid for before the next one is made: however many
 * cells one looks at, a crew's decisions come to no more than {@link #READS_PER_TICK} a tick over time. The server has
 * 50 ms for a tick and stops itself once it is 60 s behind; an idle body that thought through a house of cells nobody
 * could reach on every tick of a teammate's walk brought it there (live, 2026-12-29).
 *
 * <p>Counted in cells read, not in time, so that a run is the same on every machine.
 */
final class Pace {
    /**
     * Cells the decisions of one crew read in a tick, over time: some 20 ms on the machine this was measured on. With 130,000 the
     * ten of the live tower stood waiting for their next thought up to half of the time, and the server's tick had room (December 30).
     */
    static final long READS_PER_TICK = 220_000;
    /**
     * Ticks of thinking a body that comes from its work may owe and still think, so that it need not stand about after
     * one hard decision. One that waits anyway has paid for its last look before it takes another.
     */
    static final long GRACE = 40;

    /** What a crew has read, whoever did. */
    static final class Common {
        private double paidAt = Double.NEGATIVE_INFINITY;
    }

    private final Common crew;
    /** The tick at which all it read is paid for out of its own share. */
    private double paidAt = Double.NEGATIVE_INFINITY;

    Pace() {
        this(new Common());
    }

    Pace(Common crew) {
        this.crew = crew;
    }

    /** It may make a decision now: its own share pays for it, or, for one that comes from its work, what the others leave of theirs. */
    boolean free(boolean waiting, long tick) {
        return paidAt <= (waiting ? tick : tick + GRACE) || !waiting && crew.paidAt <= tick;
    }

    /** It may make its next decision at once: the job is about to end for want of one. */
    void forgive() {
        paidAt = Double.NEGATIVE_INFINITY;
    }

    /** It read {@code reads} cells for a decision, as one of a crew of {@code bodies}. */
    void spent(long reads, int bodies, long tick) {
        paidAt = Math.max(paidAt, tick) + (double) reads * Math.max(1, bodies) / READS_PER_TICK;
        crew.paidAt = Math.max(crew.paidAt, tick) + (double) reads / READS_PER_TICK;
    }
}
