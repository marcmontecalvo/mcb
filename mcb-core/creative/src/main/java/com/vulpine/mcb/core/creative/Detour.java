package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * What to change for a while so a cell nothing else gets to can be worked: blocks to add under it (a chain), or blocks
 * to take out on the way to it (a dig). {@code cells} is in the order to put them back; {@code lost} are the blocks that
 * fall off with them.
 */
record Detour(LinkedHashMap<Cell, String> cells, Set<Cell> lost, double cost) {
    static final String FILLER = "minecraft:dirt";
    private static final int MAX_CELLS = 20_000;
    /** Cells looked at for the shortest line of filler, and how long a straight one may be when there is none that near. */
    private static final int CHAIN_CELLS = 4_000;
    private static final int STRAIGHT = 384;
    private static final double SOLID = 8;
    private static final double HOLDS = 30;
    /** A block that could only be put back with filler beside it, for which this very way may be dug. */
    private static final double FILLED = 400;
    /** Cells past the body and the target that a dig may go round by. */
    private static final int ROUND = 4;

    /**
     * Filler from the nearest block something can be placed against to a side of the cell where {@code state} can be
     * placed against it, straight down first. Where only something thin that hangs on a wall is in the way, such as a lever,
     * the filler takes its place for a while. A cell far out in the air gets one straight line.
     */
    static Optional<Detour> chain(ReachWorld world, Cell cell, String state) {
        Map<Cell, Cell> from = new HashMap<>();
        Deque<Cell> open = new ArrayDeque<>(List.of(cell));
        from.put(cell, cell);
        List<Cell> beside = new ArrayList<>();
        while (!open.isEmpty() && from.size() < CHAIN_CELLS) {
            Cell at = open.poll();
            if (!at.equals(cell) && held(world.with(Map.of(at, BlockState.AIR)), at, FILLER)) {
                List<Cell> way = new ArrayList<>();
                for (Cell c = at; !c.equals(cell); c = from.get(c)) {
                    way.add(c);
                }
                Collections.reverse(way);
                return Optional.of(filled(way));
            }
            for (Face face : OUTWARD) {
                Cell next = face.step(at);
                String there = world.state(next);
                if (there == null || from.containsKey(next) || !world.blocks().replaceable(there)
                        && !(at.equals(cell) && world.collision(next).isEmpty() && dependants(world, next).isEmpty())
                        || at.equals(cell) && !held(world.with(Map.of(next, FILLER)), cell, state)) {
                    continue;
                }
                if (at.equals(cell)) {
                    beside.add(next);
                }
                from.put(next, at);
                open.add(next);
            }
        }
        return open.isEmpty() ? Optional.empty() : straight(world, cell, beside).map(Detour::filled);
    }

    private static final List<Face> OUTWARD = List.of(Face.DOWN, Face.NORTH, Face.SOUTH, Face.WEST, Face.EAST, Face.UP);

    private static Detour filled(List<Cell> way) {
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        way.forEach(c -> cells.put(c, FILLER));
        return new Detour(cells, Set.of(), 0);
    }

    /** The shortest straight line from one of these cells to where something can be placed. */
    private static Optional<List<Cell>> straight(ReachWorld world, Cell cell, List<Cell> beside) {
        List<Cell> best = null;
        for (Cell first : beside) {
            for (Face face : OUTWARD) {
                List<Cell> way = new ArrayList<>(List.of(first));
                int most = best == null ? STRAIGHT : best.size();
                while (way.size() < most) {
                    Cell last = way.get(way.size() - 1);
                    if (held(world, last, FILLER)) {
                        best = way;
                        break;
                    }
                    Cell next = face.step(last);
                    String there = world.state(next);
                    if (next.equals(cell) || there == null || !world.blocks().replaceable(there)) {
                        break;
                    }
                    way.add(next);
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /** Whether a block beside the cell can be clicked to place this state in it. */
    static boolean held(ReachWorld world, Cell cell, String state) {
        return !new ReachCheck(world).holders(cell, state).isEmpty();
    }

    private record Node(Cell at, double cost, Node from, List<Cell> cleared, boolean sees) {
        Node(Cell at, double cost, Node from, List<Cell> cleared) {
            this(at, cost, from, cleared, false);
        }

        Map<Cell, String> open() {
            Map<Cell, String> out = new HashMap<>();
            for (Node n = this; n != null; n = n.from) {
                n.cleared.forEach(c -> out.put(c, BlockState.AIR));
            }
            return out;
        }
    }

    /** It takes something out that only filler can bring back: another way in may be better. */
    boolean dear() {
        return cost >= FILLED;
    }

    /** The cheapest way through blocks from a body to where the step can be done. */
    static Optional<Detour> dig(ReachWorld world, Cell body, Cell cell, Step step, Fittings fittings) {
        Set<Cell> keep = new HashSet<>(Set.of(cell));
        if (step.kind() == Step.Kind.PLACE) {
            BlockTable.Support support = world.blocks().support(step.what());
            Cell on = support == null ? null : support.cell(cell);
            if (on != null) {
                keep.add(on);
            }
            if (world.blocks().gravity(step.what())) {
                keep.add(cell.offset(0, -1, 0));
            }
        }
        Air air = new Air(world);
        Cell start = near(air, body, cell);
        // The block shuts its own cell: whoever came through there could not get out again.
        boolean fills = step.kind() == Step.Kind.PLACE && !world.shapes().collision(step.what()).isEmpty();
        // Only blocks between here and there matter: the open air all round would use up the search.
        Box round = Box.of(start, cell).grow(ROUND);
        PriorityQueue<Node> open = new PriorityQueue<>(
                Comparator.comparingDouble(n -> n.cost + left(n.at, cell, Hands.FAR)));
        Set<Cell> done = new HashSet<>();
        open.add(new Node(start, 0, null, List.of()));
        while (!open.isEmpty() && done.size() < MAX_CELLS) {
            Node node = open.poll();
            if (node.sees) {
                return Optional.of(of(world, node));
            }
            if (!done.add(node.at)) {
                continue;
            }
            if (left(node.at, cell, Hands.FAR) == 0
                    && new Hands(world.with(node.open()), fittings).can(step, cell, node.at)) {
                return Optional.of(of(world, node));
            }
            if (step.kind() == Step.Kind.FILL && left(node.at, cell, Hands.FAR) == 0) {
                seen(world, node, step, cell, keep, fittings).ifPresent(open::add);
            }
            for (Face face : Face.values()) {
                Cell next = face.step(node.at);
                if (done.contains(next) || !round.contains(next) || fills && (next.equals(cell) || next.offset(0, 1, 0).equals(cell))) {
                    continue;
                }
                List<Cell> cleared = inTheWay(world, air, node, next);
                double cost = cleared == null ? -1 : cost(world, cleared, keep, node, step.kind() == Step.Kind.BREAK ? cell : null, fittings);
                if (cost >= 0) {
                    open.add(new Node(next, node.cost + 1 + cost, node, cleared));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * From the same place, with what hides the cell taken out. Going in there does not always do: the side of a sign that
     * is to be written on is seen from beside it only.
     */
    private static Optional<Node> seen(ReachWorld world, Node node, Step step, Cell cell, Set<Cell> keep, Fittings fittings) {
        Map<Cell, String> open = node.open();
        List<Cell> hiding = new ReachCheck(world.with(open)).between(ReachCheck.eyeAt(node.at), cell);
        hiding.forEach(c -> open.put(c, BlockState.AIR));
        if (hiding.isEmpty() || !new Hands(world.with(open), fittings).can(step, cell, node.at)) {
            return Optional.empty();
        }
        double cost = cost(world, hiding, keep, node, null, fittings);
        return cost < 0 ? Optional.empty() : Optional.of(new Node(node.at, node.cost + cost, node, hiding, true));
    }

    /** Where the body can fly to near the cell without breaking anything; its own cell when it is shut in. */
    private static Cell near(Air air, Cell body, Cell cell) {
        return FlyPath.into(air, Air.centre(body), Box.of(cell, cell).grow(2 * ROUND), c -> true)
                .map(way -> way.get(way.size() - 1)).orElse(body);
    }

    /** At least how many cells a body has to go until its eye is within {@code reach} of the cell. */
    private static double left(Cell from, Cell cell, double reach) {
        return Hands.left(ReachCheck.eyeAt(from), cell, reach);
    }

    private static Detour of(ReachWorld world, Node goal) {
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        Set<Cell> lost = new LinkedHashSet<>();
        for (Node n = goal; n != null; n = n.from) {
            n.cleared.forEach(c -> cells.put(c, BlockState.AIR));
        }
        cells.keySet().forEach(c -> lost.addAll(dependants(world, c)));
        lost.removeAll(cells.keySet());
        return new Detour(cells, lost, goal.cost);
    }

    /** The blocks to take out to get from one middle to the next; null when that does not open the way. */
    private static List<Cell> inTheWay(ReachWorld world, Air air, Node node, Cell next) {
        if (!air.known(next) || !air.known(next.offset(0, 1, 0))) {
            return null;
        }
        if (air.fits(next) && air.clear(Air.centre(node.at), Air.centre(next))) {
            return List.of();
        }
        Map<Cell, String> open = node.open();
        List<Cell> cleared = new ArrayList<>();
        Cell at = node.at;
        List<List<Cell>> tries = List.of(
                List.of(),
                List.of(next, next.offset(0, 1, 0)),
                List.of(at, at.offset(0, 1, 0), next.offset(0, -1, 0), at.offset(0, -1, 0)));
        for (List<Cell> more : tries) {
            for (Cell c : more) {
                if (!open.containsKey(c) && !world.collision(c).isEmpty()) {
                    cleared.add(c);
                    open.put(c, BlockState.AIR);
                }
            }
            Air then = new Air(world.with(open));
            if (then.fits(next) && then.clear(Air.centre(at), Air.centre(next))) {
                return cleared;
            }
        }
        return null;
    }

    private static double cost(ReachWorld world, List<Cell> cleared, Set<Cell> keep, Node node, Cell gone,
                               Fittings fittings) {
        double cost = 0;
        // Nothing can be put back against what is out as well, or is taken out for good.
        Map<Cell, String> out = cleared.isEmpty() ? Map.of() : node.open();
        cleared.forEach(c -> out.put(c, BlockState.AIR));
        if (gone != null && !cleared.isEmpty()) {
            out.put(gone, BlockState.AIR);
        }
        ReachWorld open = world.with(out);
        for (Cell c : cleared) {
            String state = world.state(c);
            String above = world.state(c.offset(0, 1, 0));
            if (keep.contains(c) || state == null || world.blocks().hardness(state) < 0
                    || above != null && world.blocks().gravity(above)) {
                return -1;
            }
            Set<Cell> lost = dependants(world, c);
            if (!Collections.disjoint(lost, keep)) {
                return -1;
            }
            cost += SOLID + HOLDS * (lost.size() + fittings.on(c))
                    + (held(open, c, state) ? 0 : FILLED);
        }
        return cost;
    }

    /** What goes with a block that is broken: its other half and all that hangs on it. */
    static Set<Cell> dependants(ReachWorld world, Cell cell) {
        Set<Cell> out = new LinkedHashSet<>();
        Deque<Cell> open = new ArrayDeque<>(List.of(cell));
        while (!open.isEmpty()) {
            Cell at = open.poll();
            String state = world.state(at);
            Set<Cell> gone = new LinkedHashSet<>();
            if (state != null) {
                Step.other(at, state).filter(o -> same(state, world.state(o))).ifPresent(gone::add);
            }
            for (Face face : Face.values()) {
                Cell next = face.step(at);
                String there = world.state(next);
                BlockTable.Support support = there == null ? null : world.blocks().support(there);
                if (support != null && at.equals(support.cell(next))) {
                    gone.add(next);
                }
            }
            for (Cell c : gone) {
                if (!c.equals(cell) && out.add(c)) {
                    open.add(c);
                }
            }
        }
        return out;
    }

    private static boolean same(String a, String b) {
        return b != null && BlockState.name(a).equals(BlockState.name(b));
    }
}
