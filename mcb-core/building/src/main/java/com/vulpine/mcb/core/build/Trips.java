package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What a walk on a wide site is worth: the blocks it leads to against the ticks it takes, so that a body does not cross
 * the site, or climb down a floor and up again, for one cell while there is a room to fill beside it. On the first floor
 * of a tower of 157 by 87 a crew of ten placed 3,700 blocks in 1,000 ticks; two floors up, with the nearest cell as the
 * crow flies chosen whatever its height, it went up and down the stairs for half of its walking time and placed 600.
 */
final class Trips {
    /** Ticks a block is worth: about what one takes on the whole, walks and all. */
    private static final double BLOCK = 12;
    /** Ticks it is worth to be done with a zone's layer: the next one opens, and nobody has to come back for the rest. */
    private static final double LAYER = 70;
    /** Ticks a block takes with the body in the right room. */
    private static final double PLACE = 4;
    /** The same over all of a load, which goes to many rooms. */
    private static final double SPREAD = 10;
    /** Blocks of a zone that count: a stand or two. */
    private static final int MOST = 40;
    /** Ticks each walk takes besides its length: to decide, to set off, to stop. */
    private static final double SET_OFF = 20;
    /** A body reaches this far over and under its feet; what is higher or lower is on another floor. */
    private static final int OVER = 5, UNDER = 3;
    /** Blocks to the stairs and back, and for each block of height, half of them on the way back. */
    private static final double STAIRS = 40, STEP = 4;
    private static final int STACK = 64;
    /** No load is worth more than this. */
    static final double BEST_LOAD = BLOCK / SPREAD;
    /** Another zone is looked at too when it may be this much better than the best walk found: each look costs the body thought. */
    static final double BETTER = 1.5;
    /** Blocks a stand is looked for at once: about what two stands reach. The search takes the square of it. */
    private static final int AT_ONCE = 24;

    private Trips() {}

    /**
     * The blocks of one zone in the parts a stand is looked for: the one of its layer that is nearest to {@code feet} with
     * those round it, then the nearest that is left with those round it, until none of the layer is left. A room dug out
     * of the ground asks for 400 blocks at once, and one search for all of them took seconds.
     */
    static List<List<BuildTask>> parts(List<BuildTask> tasks, Cell feet) {
        List<List<BuildTask>> out = new ArrayList<>();
        List<BuildTask> left = tasks;
        while (true) {
            Cell first = left.stream().filter(t -> !t.reachOnly()).map(BuildTask::cell)
                .min(Comparator.comparingLong(feet::distanceSquared).thenComparing(c -> c)).orElse(null);
            if (first == null) return out;
            if (left.size() > AT_ONCE) {
                left = left.stream().sorted(Comparator.comparingLong((BuildTask t) -> first.distanceSquared(t.cell())).thenComparing(BuildTask::cell)).toList();
            }
            int n = Math.min(AT_ONCE, left.size());
            out.add(left.subList(0, n));
            left = left.subList(n, left.size());
        }
    }

    /** The most that going to the zone for {@code tasks} may be worth; 0 when there is nothing to do there. */
    static double zone(List<BuildTask> tasks, Cell feet, boolean held) {
        double way = Double.MAX_VALUE;
        for (BuildTask t : tasks) if (!t.reachOnly()) way = Math.min(way, way(feet, t.cell()));
        return way == Double.MAX_VALUE ? 0 : walk(tasks.size(), way, held);
    }

    /** What a walk of {@code way} blocks is worth that leads to a zone with so many blocks to place. */
    static double walk(int blocks, double way, boolean held) {
        int n = Math.min(blocks, MOST);
        return (held ? 0.5 : 1) * (BLOCK * n + LAYER) / (way / Scout.WALK_BLOCKS_PER_TICK + PLACE * n + SET_OFF);
    }

    /** What a trip to {@code chest} for so many blocks is worth. One for less than a stack is none: the bag is as good as full. */
    static double load(int blocks, Cell chest, Cell feet) {
        if (blocks < STACK || chest == null) return 0;
        return BLOCK * blocks / (2 * way(feet, chest) / Scout.WALK_BLOCKS_PER_TICK + SPREAD * blocks);
    }

    private static double way(Cell feet, Cell to) {
        int off = Math.max(to.y() - feet.y() - OVER, feet.y() - UNDER - to.y());
        return Scout.flat(feet, to) + (off > 0 ? STAIRS + STEP * off : 0);
    }
}
