package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.build.BuildTask;
import com.vulpine.mcb.core.build.WorkReach;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.sim.SimCosts;
import com.vulpine.mcb.core.sim.SimRules;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;

/**
 * {@link WorkReach} over the simulator's own rules, so a spot it names is one a {@link
 * com.vulpine.mcb.core.sim.SimBody} can walk to and work from: the flood makes the moves the sim's
 * path finder makes (4 straight, 4 diagonal, a step up of 1, drops to 3; the same costs, node limit
 * and radius), and a task counts as reached from a stand when the sim's reach test passes there and,
 * for a place, the cell has a face to place against. Stands are walking-blocks from the start.
 */
public final class SimReach implements WorkReach {
    /** The sim path finder's limits (PathFinder is package-private there; these mirror it). */
    static final int NODE_LIMIT = 20000;
    static final int RADIUS = 64;
    static final int MAX_DROP = 3;
    private static final double DROP_COST = 0.5;
    private static final double SQRT2 = Math.sqrt(2);
    private static final int[][] STRAIGHT = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAGONAL = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    /** Eye 1.62 above the feet, reach 4.5: feet from 6 below to 3 above the target, 4 to each side. */
    private static final int SIDE = 4, BELOW = 6, ABOVE = 3;
    /** Room around the tasks for the way there (a path round a wall, out of a door). */
    static final int MARGIN = 16;

    private final WorldView world;
    private final SimRules rules;
    private final double stepUp;
    private long floods;
    private long floodNanos;
    private long ways;
    private long wayNanos;

    public SimReach(WorldView world, SimRules rules, SimCosts costs) {
        this.world = world;
        this.rules = rules;
        this.stepUp = Math.max(1.0, costs.walkBlocksPerTick() / costs.climbBlocksPerTick());
    }

    /** Spot searches made and the time they took (the bench reports both). */
    public long floods() {
        return floods;
    }

    public double floodMillis() {
        return floodNanos / 1e6;
    }

    @Override
    public String check(Cell feet, BuildTask task) {
        Goal.Purpose purpose = switch (task.kind()) {
            case BREAK -> Goal.Purpose.BREAK;
            case USE -> Goal.Purpose.USE;
            case PLACE, SCAFFOLD -> Goal.Purpose.PLACE;
        };
        String why = rules.reach(world, feet, task.cell(), purpose);
        if (why != null) return why;
        if (purpose == Goal.Purpose.PLACE && !hasFace(task.cell())) return "no_support_face";
        return null;
    }

    @Override
    public Spots spots(Cell from, Collection<BuildTask> tasks, Set<Cell> taken) {
        long t0 = System.nanoTime();
        floods++;
        Map<Cell, Double> walk = new HashMap<>();
        boolean complete = flood(from, taken, bounds(from, tasks), walk);
        Map<Cell, List<BuildTask>> covers = new LinkedHashMap<>();
        for (BuildTask t : tasks) {
            Cell c = t.cell();
            for (int dy = -BELOW; dy <= ABOVE; dy++) {
                for (int dx = -SIDE; dx <= SIDE; dx++) {
                    for (int dz = -SIDE; dz <= SIDE; dz++) {
                        Cell stand = c.offset(dx, dy, dz);
                        if (!walk.containsKey(stand) || check(stand, t) != null) continue;
                        covers.computeIfAbsent(stand, k -> new ArrayList<>()).add(t);
                    }
                }
            }
        }
        List<Spot> out = new ArrayList<>(covers.size());
        covers.forEach((stand, list) -> out.add(new Spot(stand, walk.get(stand), List.copyOf(list))));
        floodNanos += System.nanoTime() - t0;
        return new Spots(out, complete);
    }

    @Override
    public List<Cell> wayOut(Cell from, Set<Cell> blocked, Predicate<Cell> out) {
        long t0 = System.nanoTime();
        ways++;
        try {
            if (out.test(from)) return List.of(from);
            // breadth first over the same moves: any way out will do, the body is not walking it now
            Map<Cell, Cell> parent = new HashMap<>();
            parent.put(from, from);
            ArrayDeque<Cell> queue = new ArrayDeque<>();
            queue.add(from);
            while (!queue.isEmpty() && parent.size() <= NODE_LIMIT) {
                Cell n = queue.poll();
                for (Cell next : neighbours(n)) {
                    if (parent.containsKey(next)) continue;
                    if (Math.abs(next.x() - from.x()) > RADIUS || Math.abs(next.z() - from.z()) > RADIUS) continue;
                    if (cost(n, next, blocked) < 0) continue;
                    parent.put(next, n);
                    if (out.test(next)) return path(parent, next);
                    queue.add(next);
                }
            }
            return null;
        } finally {
            wayNanos += System.nanoTime() - t0;
        }
    }

    private static List<Cell> neighbours(Cell n) {
        List<Cell> out = new ArrayList<>(24);
        for (int[] d : STRAIGHT) {
            for (int dy = 1; dy >= -MAX_DROP; dy--) out.add(n.offset(d[0], dy, d[1]));
        }
        for (int[] d : DIAGONAL) out.add(n.offset(d[0], 0, d[1]));
        out.add(n.offset(0, 1, 0));
        out.add(n.offset(0, -1, 0));
        return out;
    }

    private static List<Cell> path(Map<Cell, Cell> parent, Cell end) {
        List<Cell> out = new ArrayList<>();
        for (Cell c = end; ; c = parent.get(c)) {
            out.add(c);
            if (parent.get(c).equals(c)) break;
        }
        Collections.reverse(out);
        return out;
    }

    /** Way-out searches made and their time (the bench reports both). */
    public long ways() {
        return ways;
    }

    public double wayMillis() {
        return wayNanos / 1e6;
    }

    /**
     * Where the flood may go: the tasks and the start with {@link #MARGIN} blocks around them. A flood
     * of the whole loaded yard ran into the node limit before it had seen every stand by the house,
     * so a search never came out complete and cells no stand reaches were never set aside.
     */
    private static int[] bounds(Cell from, Collection<BuildTask> tasks) {
        int[] b = {from.x(), from.y(), from.z(), from.x(), from.y(), from.z()};
        for (BuildTask t : tasks) {
            Cell c = t.cell();
            b[0] = Math.min(b[0], c.x());
            b[1] = Math.min(b[1], c.y());
            b[2] = Math.min(b[2], c.z());
            b[3] = Math.max(b[3], c.x());
            b[4] = Math.max(b[4], c.y());
            b[5] = Math.max(b[5], c.z());
        }
        return new int[] {b[0] - MARGIN, b[1] - MARGIN, b[2] - MARGIN, b[3] + MARGIN, b[4] + MARGIN, b[5] + MARGIN};
    }

    private static boolean inside(int[] b, Cell c) {
        return c.x() >= b[0] && c.y() >= b[1] && c.z() >= b[2] && c.x() <= b[3] && c.y() <= b[4] && c.z() <= b[5];
    }

    /** Uniform-cost flood of standable cells inside {@code box}; false when it hit the node limit. */
    private boolean flood(Cell start, Set<Cell> taken, int[] box, Map<Cell, Double> best) {
        return flood(start, taken, box, best, null);
    }

    private boolean flood(Cell start, Set<Cell> taken, int[] box, Map<Cell, Double> best, Map<Cell, Cell> parents) {
        PriorityQueue<Node> open = new PriorityQueue<>();
        Map<Cell, Double> seen = new HashMap<>();
        seen.put(start, 0.0);
        open.add(new Node(start, 0.0));
        int expanded = 0;
        while (!open.isEmpty()) {
            Node n = open.poll();
            if (best.containsKey(n.cell)) continue;
            best.put(n.cell, n.cost);
            if (++expanded > NODE_LIMIT) return false;
            for (int[] d : STRAIGHT) {
                for (int dy = 1; dy >= -MAX_DROP; dy--) relax(start, box, n, n.cell.offset(d[0], dy, d[1]), taken, best, seen, open, parents);
            }
            for (int[] d : DIAGONAL) relax(start, box, n, n.cell.offset(d[0], 0, d[1]), taken, best, seen, open, parents);
            relax(start, box, n, n.cell.offset(0, 1, 0), taken, best, seen, open, parents);
            relax(start, box, n, n.cell.offset(0, -1, 0), taken, best, seen, open, parents);
        }
        return true;
    }

    private void relax(Cell start, int[] box, Node n, Cell next, Set<Cell> taken, Map<Cell, Double> best,
                       Map<Cell, Double> seen, PriorityQueue<Node> open, Map<Cell, Cell> parents) {
        if (Math.abs(next.x() - start.x()) > RADIUS || Math.abs(next.z() - start.z()) > RADIUS) return;
        if (!inside(box, next)) return;
        if (best.containsKey(next)) return;
        double step = cost(n.cell, next, taken);
        if (step < 0) return;
        double total = n.cost + step;
        Double known = seen.get(next);
        if (known == null || total < known) {
            seen.put(next, total);
            if (parents != null) parents.put(next, n.cell);
            open.add(new Node(next, total));
        }
    }

    private double cost(Cell from, Cell to, Set<Cell> taken) {
        int dx = to.x() - from.x(), dz = to.z() - from.z(), dy = to.y() - from.y();
        if (Math.abs(dx) + Math.abs(dz) == 2) {
            if (dy != 0 || held(taken, to) || !rules.standable(world, to)) return -1;
            for (Cell side : List.of(new Cell(to.x(), from.y(), from.z()), new Cell(from.x(), from.y(), to.z()))) {
                if (held(taken, side) || !rules.passable(world, side) || !rules.passable(world, side.offset(0, 1, 0))) return -1;
            }
            return SQRT2;
        }
        if (held(taken, to) || !rules.standable(world, to)) return -1;
        if (dx == 0 && dz == 0) return climb(from, to, dy, taken);
        if (dy == 0) return 1;
        if (dy == 1) return !taken.contains(from.offset(0, 2, 0)) && rules.passable(world, from.offset(0, 2, 0)) ? stepUp : -1;
        for (int y = to.y() + 2; y <= from.y() + 1; y++) {
            Cell c = new Cell(to.x(), y, to.z());
            if (taken.contains(c) || !rules.passable(world, c)) return -1;
        }
        return 1 + DROP_COST * -dy;
    }

    /**
     * A body inside scaffolding climbs it straight up (the game's scaffolding is climbable) and goes
     * straight down into it; the simulator's path finder has only the step up to a neighbour, so
     * {@link FaceBody} walks these moves itself.
     */
    private double climb(Cell from, Cell to, int dy, Set<Cell> taken) {
        if (dy == 1) {
            boolean inside = States.isScaffolding(world.state(from));
            return inside && !taken.contains(from.offset(0, 2, 0)) ? stepUp : -1;
        }
        return dy == -1 && States.isScaffolding(world.state(to)) ? 1 : -1;
    }

    /** The cells of the cheapest route from {@code from} to {@code goal} on the moves of {@link #spots}, or null. */
    public List<Cell> route(Cell from, Cell goal, Set<Cell> taken) {
        Map<Cell, Cell> parents = new HashMap<>();
        Map<Cell, Double> best = new HashMap<>();
        int[] box = bounds(from, List.of());
        box = new int[] {Math.min(box[0], goal.x() - MARGIN), Math.min(box[1], goal.y() - MARGIN), Math.min(box[2], goal.z() - MARGIN),
            Math.max(box[3], goal.x() + MARGIN), Math.max(box[4], goal.y() + MARGIN), Math.max(box[5], goal.z() + MARGIN)};
        flood(from, taken, box, best, parents);
        if (!best.containsKey(goal)) return null;
        List<Cell> out = new ArrayList<>();
        for (Cell c = goal; !c.equals(from); c = parents.get(c)) out.add(c);
        out.add(from);
        Collections.reverse(out);
        return out;
    }

    private static boolean held(Set<Cell> taken, Cell feet) {
        return !taken.isEmpty() && (taken.contains(feet) || taken.contains(feet.offset(0, 1, 0)));
    }

    private boolean hasFace(Cell c) {
        for (int[] f : FACES) {
            Cell n = c.offset(f[0], f[1], f[2]);
            String s = world.state(n);
            if (s == null) continue;
            String name = BlockState.name(s);
            if (name.equals("minecraft:water") || name.equals("minecraft:lava")) continue;
            // scaffolding is no solid block but the game places against its side (see FaceBody)
            if (!rules.passable(world, n) || BlockState.name(s).equals("minecraft:scaffolding")) return true;
        }
        return false;
    }

    private record Node(Cell cell, double cost) implements Comparable<Node> {
        @Override
        public int compareTo(Node o) {
            int c = Double.compare(cost, o.cost);
            return c != 0 ? c : cell.compareTo(o.cell);
        }
    }
}
