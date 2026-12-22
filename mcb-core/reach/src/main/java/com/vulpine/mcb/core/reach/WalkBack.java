package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeSet;

/**
 * The walks that end in some stands, followed backward until they meet a flood that was cut off. In open country
 * {@link WalkFlood} always hits its limit, and that it did not get to a roof then says nothing; that no walk leads
 * up to the roof is known from the roof's side, which is small.
 *
 * @param stand   the stand whose walk met the flood first; null when none did
 * @param cost    what the whole walk to it costs; -1 when none met
 * @param limited the limit stopped the search before every walk was followed to its beginning: nothing is known
 */
record WalkBack(Cell stand, int cost, boolean limited) {
    /** @param rank what the whole walk by this cell is thought to cost; the search follows the cheapest first */
    private record Node(int rank, int cost, Cell cell, Cell stand) {}

    static WalkBack meet(ReachWorld world, WalkFlood flood, Collection<Cell> stands, int maxDrop, int limit) {
        return new Search(world, flood, maxDrop, limit).run(stands);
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

        WalkBack run(Collection<Cell> stands) {
            for (Cell s : stands) if (WalkFlood.passable(world, s)) relax(s, 0, s);
            while (!heap.isEmpty()) {
                if (cost.size() > limit) return new WalkBack(null, -1, true);
                Node top = heap.poll();
                if (top.cost() > cost.get(top.cell())) continue;
                int forth = flood.cost(top.cell());
                if (forth >= 0) return new WalkBack(top.stand(), forth + top.cost(), false);
                before(top);
            }
            return new WalkBack(null, -1, false);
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
                    if (dy > 0 && !WalkFlood.rises(world, at, to)) continue;
                    come(node, at, dy > 0 ? WalkFlood.STEP_UP : WalkFlood.STEP_LEVEL);
                }
            }
            Cell below = to.offset(0, -1, 0), above = to.offset(0, 1, 0);
            if (Stands.isScaffolding(world.state(below))) come(node, below, WalkFlood.CLIMB);
            if (Stands.isScaffolding(world.state(to))) come(node, above, WalkFlood.DESCEND);
            if (world.isFlying()) flownFrom(node);
        }

        /** {@link WalkFlood}'s moves through open air, turned round: a flyer comes from above and below too. */
        private void flownFrom(Node node) {
            Cell to = node.cell();
            if (!world.standable(to)) return;
            come(node, to.offset(0, 1, 0), WalkFlood.STEP_LEVEL);
            come(node, to.offset(0, -1, 0), WalkFlood.STEP_LEVEL);
            for (int[] step : WalkFlood.STEPS) come(node, to.offset(-step[0], 0, -step[1]), WalkFlood.STEP_LEVEL);
        }

        /**
         * What is left of the way from a cell back to where the flood started. Ground bounds a walk's search, open air
         * does not: only a search that heads for the body crosses a building site within the limit.
         */
        private int left(Cell c) {
            if (flood == null || !world.isFlying()) return 0;
            Cell from = flood.from();
            return WalkFlood.STEP_LEVEL * (Math.abs(c.x() - from.x()) + Math.abs(c.y() - from.y()) + Math.abs(c.z() - from.z()));
        }

        /** Where the flood started counts whatever it is: a body stands there. */
        private void come(Node node, Cell at, int step) {
            if (flood != null && at.equals(flood.from()) || WalkFlood.passable(world, at)) relax(at, node.cost() + step, node.stand());
        }

        private void relax(Cell c, int sofar, Cell stand) {
            Integer known = cost.get(c);
            if (known != null && known <= sofar) return;
            cost.put(c, sofar);
            heap.add(new Node(sofar + left(c), sofar, c, stand));
        }
    }
}
