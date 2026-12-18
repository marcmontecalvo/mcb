package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * companion_body._walkable as it was recorded: a body steps down past whatever is in the way of the drop, and sinks
 * out of the bottom of a hanging scaffold, steps up with no head room for the jump and stands in the upper half of a
 * door, and it stands only on floors topped at a cell bottom. {@code real} adds the rules Python left out, and walks
 * floors partway up a cell (a slab, a stair's lower step) rising at most a block, as the body and its planner do.
 */
final class PythonWalk {
    private record Node(int cost, Cell cell) {}

    private PythonWalk() {}

    static Map<Cell, Integer> costs(ReachWorld world, Cell from, int maxDrop, boolean real) {
        var cost = new HashMap<Cell, Integer>();
        var heap = new PriorityQueue<Node>(Comparator.comparingInt(Node::cost).thenComparing(Node::cell));
        cost.put(from, 0);
        heap.add(new Node(0, from));
        while (!heap.isEmpty()) {
            Node top = heap.poll();
            if (top.cost() > cost.get(top.cell())) continue;
            Cell at = top.cell();
            for (int[] step : WalkFlood.STEPS) {
                for (int dy = 1; dy >= -maxDrop; dy--) {
                    Cell node = at.offset(step[0], dy, step[1]);
                    if (!passable(world, node, real)) continue;
                    if (real && dy > 0 && !WalkFlood.stepsUp(world, at, node)) continue;
                    if (real && dy < 0 && !world.clear(node, node.y() + 1, at.y() + 1.8)) break;
                    relax(cost, heap, node, top.cost() + (dy > 0 ? WalkFlood.STEP_UP : WalkFlood.STEP_LEVEL));
                    break;
                }
            }
            Cell up = at.offset(0, 1, 0), down = at.offset(0, -1, 0);
            boolean inside = Stands.isScaffolding(world.state(at));
            if (inside && passable(world, up, real)) relax(cost, heap, up, top.cost() + WalkFlood.CLIMB);
            boolean sinks = Stands.isScaffolding(world.state(down)) || inside && !real;
            if (sinks && passable(world, down, real)) relax(cost, heap, down, top.cost() + WalkFlood.DESCEND);
        }
        return cost;
    }

    private static boolean passable(ReachWorld world, Cell node, boolean real) {
        // Python's standable took whole-cell feet heights; a floor partway up the cell was no stand
        if (!real && world.walkable(node) && !world.standable(node)) return false;
        if (WalkFlood.passable(world, node)) return true;
        String state = world.state(node);
        return !real && state != null && state.contains("_door[") && state.contains("half=upper") && !state.contains("iron_door")
            && state.substring(0, state.indexOf('[')).equals(com.vulpine.mcb.core.world.BlockState.name(world.state(node.offset(0, -1, 0))));
    }

    private static void relax(Map<Cell, Integer> cost, PriorityQueue<Node> heap, Cell node, int sofar) {
        Integer known = cost.get(node);
        if (known != null && known <= sofar) return;
        cost.put(node, sofar);
        heap.add(new Node(sofar, node));
    }
}
