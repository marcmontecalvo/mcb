package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * The walks that end in some stands, followed backward until they meet a flood that was cut off. In open country
 * {@link WalkFlood} always hits its limit, and that it did not get to a roof then says nothing; that no walk leads
 * up to the roof is known from the roof's side, which is small.
 *
 * @param stand   the stand whose walk met the flood first; null when none did
 * @param cost    what the whole walk to it costs; -1 when none met
 * @param limited the limit stopped the search before every walk was followed to its beginning: nothing is known
 * @param apart   when no walk met the flood: every cell from which one leads to a stand; null otherwise
 */
record WalkBack(Cell stand, int cost, boolean limited, Set<Cell> apart) {
    WalkBack(Cell stand, int cost, boolean limited) {
        this(stand, cost, limited, null);
    }

    /**
     * Cells looked at before nothing is known. It goes toward where the flood began, so a walk is met after a few hundred;
     * the rest is for the floors and roofs of a large building that no walk leads to, which are only known by all of them.
     */
    static final int LIMIT = 4 * WalkFlood.LIMIT;

    private record Node(int cost, int rank, Cell cell, Cell stand) {}

    /** What is already known of a cell a search comes to. */
    enum Known {
        NOTHING,
        /** Some walk leads to it: the search is over, its cost unknown. */
        WALKED_TO,
        /** No walk leads to it, nor to any cell a walk goes to it from: it is not followed further back. */
        NOT_FROM_HERE,
        /** No walk leads to any of the stands. */
        NEVER
    }

    static WalkBack meet(ReachWorld world, WalkFlood flood, Collection<Cell> stands, int maxDrop, int limit) {
        return meet(world, flood, stands, maxDrop, limit, c -> Known.NOTHING);
    }

    /** As the other, asking {@code known} of each cell it comes to; {@link #cost} is -1 for a walk it told of. */
    static WalkBack meet(ReachWorld world, WalkFlood flood, Collection<Cell> stands, int maxDrop, int limit, Function<Cell, Known> known) {
        return new Search(world, flood, maxDrop, limit).run(stands, known);
    }

    /** Every cell a walk to one of the stands comes by, the stands included; empty when there are more than {@code limit}. */
    static Set<Cell> before(ReachWorld world, Collection<Cell> stands, int maxDrop, int limit) {
        return new Search(world, null, maxDrop, limit).all(stands);
    }

    private static final class Search {
        private final ReachWorld world;
        private final WalkFlood flood;
        private final int maxDrop;
        private final int limit;
        private final Map<Cell, Integer> cost = new HashMap<>();
        private final PriorityQueue<Node> heap = new PriorityQueue<>(Comparator.comparingInt(Node::rank)
            .thenComparing(Node::cell).thenComparing(Node::stand));

        Search(ReachWorld world, WalkFlood flood, int maxDrop, int limit) {
            this.world = world;
            this.flood = flood;
            this.maxDrop = maxDrop;
            this.limit = limit;
        }

        WalkBack run(Collection<Cell> stands, Function<Cell, Known> known) {
            for (Cell s : stands) if (WalkFlood.passable(world, s)) relax(s, 0, s);
            while (!heap.isEmpty()) {
                if (cost.size() > limit) return new WalkBack(null, -1, true);
                Node top = heap.poll();
                if (top.cost() > cost.get(top.cell())) continue;
                int forth = flood.cost(top.cell());
                if (forth >= 0) return new WalkBack(top.stand(), forth + top.cost(), false);
                switch (known.apply(top.cell())) {
                    case NOTHING -> before(top);
                    case WALKED_TO -> {
                        return new WalkBack(top.stand(), -1, false);
                    }
                    case NOT_FROM_HERE -> { }
                    case NEVER -> {
                        return new WalkBack(null, -1, false);
                    }
                }
            }
            return new WalkBack(null, -1, false, cost.keySet());
        }

        Set<Cell> all(Collection<Cell> stands) {
            for (Cell s : stands) if (WalkFlood.passable(world, s)) relax(s, 0, s);
            while (!heap.isEmpty()) {
                if (cost.size() > limit) return Set.of();
                Node top = heap.poll();
                if (top.cost() <= cost.get(top.cell())) before(top);
            }
            return new TreeSet<>(cost.keySet());
        }

        /** The cells a walk goes to this one from: the flood's steps, turned round. */
        private void before(Node node) {
            Cell to = node.cell();
            for (int[] step : WalkFlood.STEPS) {
                for (int dy = 1; dy >= -maxDrop; dy--) {
                    // a body at this height steps onto the first floor from one above its feet down
                    if (dy < 1 && WalkFlood.passable(world, to.offset(0, 1 - dy, 0))) break;
                    if (dy < 0 && !WalkFlood.falls(world, to, to.y() - dy)) break;
                    Cell at = to.offset(-step[0], -dy, -step[1]);
                    if (dy > 0 && !WalkFlood.stepsUp(world, at, to) || dy == 0 && !WalkFlood.leaps(world, at, to) || dy < 1 && !WalkFlood.room(world, at, to)) continue;
                    come(node, at, dy > 0 ? WalkFlood.STEP_UP : WalkFlood.STEP_LEVEL);
                }
            }
            Cell below = to.offset(0, -1, 0), above = to.offset(0, 1, 0);
            if (Stands.isScaffolding(world.state(below))) come(node, below, WalkFlood.CLIMB);
            if (Stands.isScaffolding(world.state(to))) come(node, above, WalkFlood.DESCEND);
        }

        /** Where the flood started counts whatever it is: a body stands there. */
        private void come(Node node, Cell at, int step) {
            if (flood != null && at.equals(flood.from()) || WalkFlood.passable(world, at)) relax(at, node.cost() + step, node.stand());
        }

        /** Steps from where the flood began, at least. */
        private int left(Cell c) {
            return flood == null ? 0 : Math.abs(c.x() - flood.from().x()) + Math.abs(c.z() - flood.from().z());
        }

        private void relax(Cell c, int sofar, Cell stand) {
            Integer known = cost.get(c);
            if (known != null && known <= sofar) return;
            cost.put(c, sofar);
            heap.add(new Node(sofar, sofar + left(c), c, stand));
        }
    }
}
