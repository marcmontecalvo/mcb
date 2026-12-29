package com.vulpine.mcb.core.reach;

/**
 * How much searching was done, in cells read: the same for the same searches on every machine, as time is not. All
 * walk floods, stand searches and sight checks read the world through {@link ReachWorld}, so none goes uncounted.
 */
public final class Effort {
    private long reads;

    void add() {
        reads++;
    }

    /** Cells read since this counter was made. */
    public long reads() {
        return reads;
    }
}
