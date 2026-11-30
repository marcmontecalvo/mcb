package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeMap;

/**
 * Edit-free walking cost from a cell (Dijkstra in steps): level moves 1, a step up 2, drops up to
 * {@code maxDrop}, wooden doors and gates, scaffolding climbs 3 and descents 2. Spots rank by it so
 * the body does not walk out of the door and round a wall to a spot a crow's distance away.
 */
public final class WalkFlood {
    /** Cells settled at most: bounds the flood around one decision. */
    public static final int LIMIT = 2500;

    private static final int[][] STEPS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int STEP_UP = 2, STEP_LEVEL = 1, CLIMB = 3, DESCEND = 2;

    private WalkFlood() {}

    /**
     * Costs of every cell the body can walk to from {@code from} (itself at 0, standable or not),
     * in cell order. The flood stops once {@code limit} cells are known.
     */
    public static Map<Cell, Integer> costs(ReachWorld world, Cell from, int maxDrop, int limit) {
        var dist = new HashMap<Cell, Integer>();
        dist.put(from, 0);
        var heap = new PriorityQueue<Node>(Comparator.comparingInt(Node::cost).thenComparing(Node::cell));
        heap.add(new Node(0, from));
        while (!heap.isEmpty() && dist.size() < limit) {
            Node top = heap.poll();
            Cell at = top.cell();
            if (top.cost() > dist.get(at)) continue; // a cheaper way here was found after this entry was queued
            for (int[] step : STEPS) {
                // The first passable cell going down from one up: a body steps onto the nearest floor, not past it.
                for (int dy = 1; dy >= -maxDrop; dy--) {
                    Cell node = at.offset(step[0], dy, step[1]);
                    if (!passable(world, node)) continue;
                    relax(dist, heap, node, top.cost() + (dy > 0 ? STEP_UP : STEP_LEVEL));
                    break;
                }
            }
            scaffoldMoves(world, dist, heap, at, top.cost());
        }
        return Collections.unmodifiableMap(new TreeMap<>(dist));
    }

    /** Up and down inside a scaffolding column; the cell over its top is a stance of its own. */
    private static void scaffoldMoves(ReachWorld world, Map<Cell, Integer> dist, PriorityQueue<Node> heap, Cell at, int cost) {
        if (Stands.isScaffolding(world.state(at))) {
            Cell up = at.offset(0, 1, 0), down = at.offset(0, -1, 0);
            if (passable(world, up)) relax(dist, heap, up, cost + CLIMB);
            if (passable(world, down)) relax(dist, heap, down, cost + DESCEND);
        } else if (Stands.isScaffolding(world.state(at.offset(0, -1, 0)))) {
            Cell down = at.offset(0, -1, 0);
            if (passable(world, down)) relax(dist, heap, down, cost + DESCEND);
        }
    }

    private static void relax(Map<Cell, Integer> dist, PriorityQueue<Node> heap, Cell node, int cost) {
        Integer known = dist.get(node);
        if (known != null && cost >= known) return;
        dist.put(node, cost);
        heap.add(new Node(cost, node));
    }

    private static boolean passable(ReachWorld world, Cell node) {
        if (world.standable(node)) return true;
        return doorOverAFloor(world, node);
    }

    /** A wooden door or fence gate is opened on the way; one over no floor is a hole. Iron doors need a redstone signal. */
    private static boolean doorOverAFloor(ReachWorld world, Cell node) {
        String state = world.state(node);
        if (state == null) return false;
        String name = BlockState.name(state);
        boolean door = (name.endsWith("_door") && !name.endsWith("iron_door")) || name.endsWith("_fence_gate");
        if (!door) return false;
        Cell under = node.offset(0, -1, 0);
        String below = world.state(under);
        return below != null && (!world.collision(under).isEmpty() || Stands.isScaffolding(below));
    }

    private record Node(int cost, Cell cell) {}
}
