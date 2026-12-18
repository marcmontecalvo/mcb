package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Where a hand-off happens: the registry the reservation goes in, the ground as the hand-off sees it (the unfiltered
 * view: it reads what it reserved), where a body may stand ({@code null}: the giver never steps aside) and how both walk.
 */
public record HandoffSite(Handoffs registry, DropView drops, Predicate<Cell> standable, WalkRules walk) {
    /** A stack this close (flat, blocks) to a body takes it. */
    static final double RANGE = 1.0;
    /** A stack this close to the giver comes back to it once the pickup delay is over. */
    static final double SUCK = 1.8;
    /** The giver stands this far from where the items landed, at least and at most. */
    static final double CLEAR = 3, CLEAR_MAX = 4.5;

    public HandoffSite {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(drops, "drops");
        Objects.requireNonNull(walk, "walk");
    }

    /** The drop is within {@code flat} blocks of the body, level enough to be picked up. */
    static boolean within(Body body, Drop drop, double flat) {
        var p = body.pose();
        return Math.hypot(drop.x() - p.x(), drop.z() - p.z()) <= flat && drop.y() - p.y() > -1.5 && drop.y() - p.y() < 2.5;
    }

    /** Places to stand {@link #CLEAR} to {@link #CLEAR_MAX} blocks from a cell, level or a step off; none without a standable test. */
    TreeSet<Cell> stands(Cell from) {
        var found = new TreeSet<Cell>();
        if (standable == null) return found;
        int r = (int) Math.ceil(CLEAR_MAX);
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                double d = Math.hypot(x, z);
                if (d < CLEAR || d > CLEAR_MAX) continue;
                for (int y = -1; y <= 1; y++) {
                    Cell c = from.offset(x, y, z);
                    if (standable.test(c)) found.add(c);
                }
            }
        }
        return found;
    }
}
