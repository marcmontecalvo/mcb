package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * What one standing cell is worth to a goal. {@code targets}: those it serves. {@code cost}: the extra ticks
 * ending a walk there costs. {@code carved}: no body fits there now, a walk that digs into it makes it a stand.
 */
public record Stand(SortedSet<Cell> targets, double cost, boolean carved) {
    /** Ticks for a stand that may not work when the body stands a little off: about what centring again costs. */
    public static final double AWKWARD = 20;
    /** Extra ticks for a submerged stand whose head is underwater (dry shoreline/surface stands stay preferred). */
    public static final double UNDERWATER = 15;

    public Stand {
        targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
    }
}
