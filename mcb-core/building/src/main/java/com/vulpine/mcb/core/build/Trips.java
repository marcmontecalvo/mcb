package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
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
    /**
     * Ticks it is worth to be done with a zone's layer: the next one opens, and nobody has to come back for the rest. Worth six blocks, single
     * ones a minute off came before three next door (the live base in the simulator, December 31).
     */
    private static final double LAYER = 15;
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

    /** The side of the boxes the cells of a flood are sorted into: what an arm reaches, so that a block looks into its own box and those round it. */
    private static final int BOX = 6;

    /** A block and the cells within an arm's length of it that the body walks to, nearest first, whatever is between. */
    record Near(BuildTask task, List<Cell> cells) {}

    /**
     * Those of {@code tasks} that a cell the body walks to is within an arm's length of, nearest first by the steps to it. Nearest as the crow
     * flies, a block behind a wall came before the one down the passage (the live base in the simulator, December 31).
     */
    static List<Near> byWalk(Collection<BuildTask> tasks, WalkFlood walks) {
        Map<Cell, Integer> costs = walks.costs();
        Map<Cell, List<Cell>> boxes = new HashMap<>();
        for (Cell c : costs.keySet()) boxes.computeIfAbsent(box(c), k -> new ArrayList<>()).add(c);
        List<Near> out = new ArrayList<>();
        for (BuildTask t : tasks) {
            Cell at = box(t.cell());
            List<Cell> cells = new ArrayList<>();
            for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
                for (Cell c : boxes.getOrDefault(at.offset(x, y, z), List.of())) if (LocalOrder.near(t, c)) cells.add(c);
            }
            if (cells.isEmpty()) continue;
            cells.sort(Comparator.comparing((Cell c) -> costs.get(c)).thenComparing(c -> c));
            out.add(new Near(t, cells));
        }
        out.sort(Comparator.comparing((Near n) -> costs.get(n.cells().getFirst())).thenComparing(n -> n.task().cell()));
        return out;
    }

    private static Cell box(Cell c) {
        return new Cell(Math.floorDiv(c.x(), BOX), Math.floorDiv(c.y(), BOX), Math.floorDiv(c.z(), BOX));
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

    /** The blocks of a zone that go in as soon as the layer under them is there: not those that hang in the air yet, which wait for other things too. */
    static int waiting(List<BuildTask> tasks) {
        return (int) tasks.stream().filter(BuildTask::reachOnly).count();
    }

    /** The most that going to the zone for {@code tasks} may be worth, with {@code waiting} blocks over them; 0 when there is nothing to do there. */
    static double zone(List<BuildTask> tasks, Cell feet, boolean held, int waiting, int front) {
        return zone(tasks, feet, held, waiting, front, 0);
    }

    /** {@code fills}: the empty buckets in the bag that water waits for; each is filled where one is. */
    static double zone(List<BuildTask> tasks, Cell feet, boolean held, int waiting, int front, int fills) {
        double way = Double.MAX_VALUE;
        Cell next = null;
        for (BuildTask t : tasks) {
            double w = t.reachOnly() ? Double.MAX_VALUE : way(feet, t.cell());
            if (w >= way) continue;
            way = w;
            next = t.cell();
        }
        int n = tasks.size() + refills(tasks, fills);
        return next == null ? 0 : walk(n, n, way, held, waiting, aside(next.y(), front));
    }

    /**
     * What filling buckets at the source among these brings besides the one: the others in the bag are filled in the same place. Counted as one block,
     * 1,350 stairs of the base waited for their water with 380 empty buckets about, and the one source was nobody's nearest (live, December 31).
     */
    static int refills(List<BuildTask> tasks, int fills) {
        return fills > 1 && tasks.stream().anyMatch(BuildTask::scoop) ? fills - 1 : 0;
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

    /** A round of the boxes comes first when it brings this much more a tick than the walk. */
    private static final double MUCH_MORE = 2;
    /** With so many blocks in the bag that go in now a body has something to do for a while. */
    private static final int PLENTY = 96;

    /** Over so long a walk (blocks) a round of the boxes comes first as soon as it is worth more, however much the body carries: what it carries goes in further off yet. */
    private static final double FAR = 125;

    /**
     * The boxes come before a walk of {@code way} for {@code there} blocks, of {@code carried} in the bag that go in now. A body did all it carried
     * something for first, and ten bots with 150 such blocks each, one here and one there, a hundred steps apart, placed 20 a minute while walls of
     * glass waited for one visit to the boxes (live tower, December 30). Then only the one or two blocks of the next stand counted: a bot made five
     * rounds in a row and placed nothing (the live tower in the simulator, December 31).
     */
    static boolean fetchFirst(Tour round, int there, int carried, double way) {
        boolean far = way > FAR;
        if (!far && (carried >= PLENTY || round.blocks() <= 2 * carried)) return false;
        return round.rate() > (far ? 1 : MUCH_MORE) * there / (way / Scout.WALK_BLOCKS_PER_TICK + PLACE * there + SET_OFF);
    }

    /** Blocks to walk to {@code to}, the stairs with it. */
    static double way(Cell feet, Cell to) {
        int off = Math.max(to.y() - feet.y() - OVER, feet.y() - UNDER - to.y());
        return Scout.flat(feet, to) + (off > 0 ? STAIRS + STEP * off : 0);
    }
}
