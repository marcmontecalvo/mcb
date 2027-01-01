package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The pistons of a drawing and what they move. A machine at rest may have a piston in that is drawn out, or the other way
 * round, and then what it moves stands one cell on from where it is drawn. That is as it should be: whoever "mended" it
 * would put a block too many into the machine, or take one out.
 */
public final class Strokes {
    private static final int[][] WAYS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    /** More blocks than a piston ever moves. */
    private static final int MOST = 12;
    private static final String HEAD = "minecraft:piston_head";

    /** {@code way} is where the blocks go, starting with the one in {@code first}. */
    private record Stroke(Cell piston, String drawn, Cell first, int[] way, Set<Cell> carried, Set<Cell> cells) {
    }

    private final Map<Cell, String> plan;
    private final Map<Cell, List<Stroke>> at = new HashMap<>();
    private final PistonChains chains;

    public Strokes(Map<Cell, String> plan) {
        this.plan = plan;
        chains = new PistonChains(plan);
        plan.forEach((cell, state) -> {
            if (!state.contains("piston[")) return;
            String name = BlockState.name(state);
            boolean sticky = name.equals("minecraft:sticky_piston");
            if (!sticky && !name.equals("minecraft:piston")) return;
            int[] ahead = Machines.way(BlockState.property(state, "facing"));
            boolean out = "true".equals(BlockState.property(state, "extended"));
            if (ahead == null || out && !sticky) return; // only a sticky one takes something back with it
            int[] way = out ? new int[] {-ahead[0], -ahead[1], -ahead[2]} : ahead;
            Cell first = out ? go(go(cell, ahead), ahead) : go(cell, ahead);
            Set<Cell> may = together(first, way, plan.keySet());
            if (may.isEmpty()) return;
            Set<Cell> cells = new LinkedHashSet<>(may);
            may.forEach(c -> cells.add(go(c, way)));
            cells.remove(cell);
            Stroke stroke = new Stroke(cell, state, first, way, may, cells);
            at.computeIfAbsent(cell, c -> new java.util.ArrayList<>()).add(stroke);
            cells.forEach(c -> at.computeIfAbsent(c, x -> new java.util.ArrayList<>()).add(stroke));
        });
    }

    /** The cells, as drawn, whose blocks the piston takes along when it goes in, or out if it is drawn in. */
    Set<Cell> carried(Cell piston) {
        for (Stroke stroke : at.getOrDefault(piston, List.of())) if (stroke.piston.equals(piston)) return stroke.carried;
        return Set.of();
    }

    /** The cells that may be right or wrong now that {@code cell} has changed. */
    public Set<Cell> with(Cell cell) {
        List<Stroke> strokes = at.get(cell);
        if (strokes == null) return chains.with(cell);
        Set<Cell> out = new HashSet<>(chains.with(cell));
        strokes.forEach(s -> out.addAll(s.cells));
        return out;
    }

    /**
     * What stands in the cell, or that nothing does, is the doing of a piston that stands the other way than drawn, with all it moves in place,
     * or that moves now.
     */
    public boolean moved(Cell cell, WorldView world) {
        if (chains.moved(cell, world)) return true;
        for (Stroke stroke : at.getOrDefault(cell, List.of())) {
            if (!cell.equals(stroke.piston) && moved(stroke, cell, world)) return true;
        }
        return false;
    }

    /**
     * What belongs in the cell as long as the piston stands the other way than drawn, where that is not there: a block that should have gone along
     * with the rest and is missing, or air where it stayed behind. Put where it is drawn, over a gap, it would do nothing, and a machine that needs
     * it to run would never move again. That is told only of the end of the column, in line with the piston: what is beside it may have been
     * left there by another one. Null for every other cell.
     *
     * @param full whether a state is a full block; anything less may drop off instead of going along
     */
    public String belongs(Cell cell, WorldView world, Predicate<String> full) {
        for (Stroke stroke : at.getOrDefault(cell, List.of())) {
            if (cell.equals(stroke.piston) || onItsWay(stroke, world)) continue;
            Set<Cell> all = together(stroke.first, stroke.way, stroke.cells), gone = gone(stroke, all, world);
            if (gone.isEmpty()) continue;
            Cell from = cell.offset(-stroke.way[0], -stroke.way[1], -stroke.way[2]);
            if (!gone.contains(from) && empty(cell, world) && ends(stroke, from, all, gone, full)) return plan.get(from);
            if (gone.contains(from) || !nameNow(cell, world).equals(name(cell))) continue; // the next one of the column stands there now
            if ((gone.contains(cell) || empty(go(cell, stroke.way), world)) && ends(stroke, cell, all, gone, full)) return BlockState.AIR;
        }
        return null;
    }

    /** It is the last block in line with the piston, and all between the two have gone. */
    private boolean ends(Stroke stroke, Cell last, Set<Cell> all, Set<Cell> gone, Predicate<String> full) {
        if (!all.contains(last) || sticks(name(last)) || !full.test(plan.get(last))) return false;
        boolean pulled = "true".equals(BlockState.property(stroke.drawn, "extended"));
        int[] on = pulled ? new int[] {-stroke.way[0], -stroke.way[1], -stroke.way[2]} : stroke.way;
        Cell at = stroke.first;
        for (int i = 0; i < MOST && !at.equals(last); i++) {
            if (!gone.contains(at) || pulled && !sticks(name(at))) return false;
            at = go(at, on);
        }
        return at.equals(last);
    }

    private static boolean empty(Cell cell, WorldView world) {
        String now = world.state(cell);
        return now != null && BlockState.isAir(now);
    }

    private static boolean onItsWay(Stroke stroke, WorldView world) {
        return Dials.moving(world.state(stroke.piston)) || stroke.cells.stream().anyMatch(c -> Dials.moving(world.state(c)));
    }

    private boolean moved(Stroke stroke, Cell cell, WorldView world) {
        // on its way: what it leaves is empty already, and in a moment it stands
        if (onItsWay(stroke, world)) return true;
        Set<Cell> gone = gone(stroke, together(stroke.first, stroke.way, stroke.cells), world);
        if (gone.contains(cell.offset(-stroke.way[0], -stroke.way[1], -stroke.way[2]))) return true;
        return gone.contains(cell) && !nameNow(cell, world).equals(name(cell)); // or it is there twice
    }

    /** Of what may move with the piston, that which has; empty when it stands as drawn, or when what is there is not its doing. */
    private Set<Cell> gone(Stroke stroke, Set<Cell> all, WorldView world) {
        String now = world.state(stroke.piston);
        if (now == null || !BlockState.name(now).equals(BlockState.name(stroke.drawn))
            || !same(stroke.drawn, now, "facing") || same(stroke.drawn, now, "extended")) return Set.of();
        Set<Cell> gone = new LinkedHashSet<>(all);
        gone.removeIf(c -> !name(c).equals(nameNow(go(c, stroke.way), world)));
        if (!gone.contains(stroke.first)) return Set.of();
        Set<Cell> come = new HashSet<>();
        gone.forEach(c -> come.add(go(c, stroke.way)));
        for (Cell c : gone) {
            String there = nameNow(c, world);
            if (!come.contains(c) && !BlockState.isAir(there) && !there.equals(HEAD) && !there.equals(name(c))) return Set.of();
        }
        // something belongs where one of them has gone, and has not gone with them
        for (Cell c : come) if (!gone.contains(c) && solid(c)) return Set.of();
        return gone;
    }

    /** What moves when {@code first} does, as drawn: what is in the way of it, and what slime and honey take along. */
    private Set<Cell> together(Cell first, int[] way, Collection<Cell> within) {
        Set<Cell> out = new LinkedHashSet<>();
        Deque<Cell> next = new ArrayDeque<>();
        if (solid(first) && within.contains(first)) next.add(first);
        while (!next.isEmpty() && out.size() < MOST) {
            Cell cell = next.poll();
            if (!out.add(cell)) continue;
            String name = name(cell);
            boolean sticks = sticks(name);
            for (int[] to : WAYS) {
                Cell near = go(cell, to);
                boolean pushed = to[0] == way[0] && to[1] == way[1] && to[2] == way[2];
                if (!within.contains(near) || !solid(near) || out.contains(near)) continue;
                String other = name(near);
                boolean slides = other.endsWith("glazed_terracotta") || sticks(other) && !other.equals(name);
                if (pushed || sticks && !slides) next.add(near);
            }
        }
        return out;
    }

    private static boolean sticks(String name) {
        return name.equals("minecraft:slime_block") || name.equals("minecraft:honey_block");
    }

    private boolean solid(Cell cell) {
        String state = plan.get(cell);
        return state != null && !BlockState.isAir(state) && !BlockState.name(state).equals(HEAD);
    }

    private String name(Cell cell) {
        return BlockState.name(plan.get(cell));
    }

    private static String nameNow(Cell cell, WorldView world) {
        String state = world.state(cell);
        return state == null ? "" : BlockState.name(state);
    }

    private static boolean same(String a, String b, String property) {
        return String.valueOf(BlockState.property(a, property)).equals(BlockState.property(b, property));
    }

    private static Cell go(Cell cell, int[] way) {
        return cell.offset(way[0], way[1], way[2]);
    }
}
