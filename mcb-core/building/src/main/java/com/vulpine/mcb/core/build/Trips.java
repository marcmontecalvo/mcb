package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    /** Blocks of a zone that count: a stand or two. */
    private static final int MOST = 40;
    /** Ticks each walk takes besides its length: to decide, to set off, to stop. */
    private static final double SET_OFF = 20;
    /** A body reaches this far over and under its feet; what is higher or lower is on another floor. */
    private static final int OVER = 5, UNDER = 3;
    /** Blocks to the stairs and back, and for each block of height, half of them on the way back. */
    private static final double STAIRS = 40, STEP = 4;
    /** Another zone is looked at too when it may be this much better than the best walk found: each look costs the body thought. */
    static final double BETTER = 1.5;
    /** Blocks a stand is looked for at once: about what two stands reach. The search takes the square of it. */
    private static final int AT_ONCE = 24;

    /** A body does the blocks this far over and under its feet from the floor it is at: a storey and a bit. */
    static final int FLOOR = 8;

    private Trips() {}

    /** To {@code to} it goes from one floor to another. */
    static boolean far(Cell feet, Cell to) {
        return Math.abs(feet.y() - to.y()) > FLOOR;
    }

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

    /**
     * Whether a cell at {@code y} is left over far below the {@code front}, the highest the crew has built: nothing waits for it, and in
     * the end one round with a full bag does all of those. While each was worth as much as the last block of a layer, ten bodies
     * went about the lower floors for one block each, and nobody laid the 2,600 of the next floor (live tower, December 30).
     */
    static boolean leftOver(int y, int front) {
        return y < front - 2 * FLOOR;
    }

    /** It is not on the floors the crew is at: left over below them, or a column that has run ahead of them, which opens nothing up there yet. */
    static boolean aside(int y, int front) {
        return leftOver(y, front) || y > front + 2 * FLOOR;
    }

    /** The most that going to the zone for {@code tasks} may be worth, with {@code waiting} blocks over them; 0 when there is nothing to do there. */
    static double zone(List<BuildTask> tasks, Cell feet, boolean held, int waiting, int front) {
        double way = Double.MAX_VALUE;
        Cell next = null;
        for (BuildTask t : tasks) {
            double w = t.reachOnly() ? Double.MAX_VALUE : way(feet, t.cell());
            if (w >= way) continue;
            way = w;
            next = t.cell();
        }
        return next == null ? 0 : walk(tasks.size(), tasks.size(), way, held, waiting, aside(next.y(), front));
    }

    /**
     * What a walk of {@code way} blocks is worth that places {@code blocks} of the {@code all} that are to be placed in a zone's
     * layer. {@code waiting}: blocks of the zone that nobody may place before those are in, and which this walk gets that much
     * nearer. Left out, the last block of a layer was the least of all walks, and ten bots never came for it.
     */
    static double walk(int blocks, int all, double way, boolean held, int waiting, boolean leftOver) {
        int n = Math.min(blocks, MOST);
        double opens = leftOver ? 0 : Math.min(waiting, MOST) * Math.min(1, blocks / (double) Math.max(1, all));
        return (held ? 0.5 : 1) * (BLOCK * (n + opens) + (leftOver ? 0 : LAYER)) / (way / Scout.WALK_BLOCKS_PER_TICK + PLACE * n + SET_OFF);
    }

    /** Ticks a visit to the boxes takes at them, and each block of a load to place where they lie together. */
    private static final double AT_THE_BOXES = 600, LAID = 10;
    /** A load for so many blocks in one place is worth a way of its own. */
    static final int LOAD = 48;
    private static final int MOST_OF_A_LOAD = 512;
    /** The parts of the site in which blocks lie together: a wall two storeys high and as wide. */
    private static final int TOGETHER = 16;
    /** Fetching comes first when it brings this much more a tick than the walk. */
    private static final double MUCH_MORE = 4;

    /**
     * The boxes come before a walk of {@code way} for {@code blocks}: what the body is to fetch goes in side by side somewhere, and brings
     * several times as much. It did all it carried something for first, and ten bots with 150 such blocks each, one here and one there, a hundred
     * steps apart, placed 20 a minute while walls of glass waited for one visit to the boxes (live tower, December 30).
     */
    static boolean fetchFirst(int blocks, double way, Cell feet, List<Assignment.Want> fetches) {
        Map<Cell, Integer> parts = new HashMap<>();
        Cell best = null;
        int most = LOAD - 1;
        for (Assignment.Want w : fetches) {
            if (w.later()) continue;
            Cell c = w.cell(), part = new Cell(Math.floorDiv(c.x(), TOGETHER), Math.floorDiv(c.y(), TOGETHER), Math.floorDiv(c.z(), TOGETHER));
            int n = parts.merge(part, 1, Integer::sum);
            if (n > most) {
                most = n;
                best = c;
            }
        }
        if (best == null) return false;
        int load = Math.min(most, MOST_OF_A_LOAD);
        double fetched = load / (2 * way(feet, best) / Scout.WALK_BLOCKS_PER_TICK + AT_THE_BOXES + LAID * load);
        return fetched > MUCH_MORE * blocks / (way / Scout.WALK_BLOCKS_PER_TICK + PLACE * blocks + SET_OFF);
    }

    /** Blocks to walk to {@code to}, the stairs with it. */
    static double way(Cell feet, Cell to) {
        int off = Math.max(to.y() - feet.y() - OVER, feet.y() - UNDER - to.y());
        return Scout.flat(feet, to) + (off > 0 ? STAIRS + STEP * off : 0);
    }
}
