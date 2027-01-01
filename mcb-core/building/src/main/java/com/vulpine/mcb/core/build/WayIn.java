package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.item.TerrainBlocks;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The way in to a place the build has closed, where stairs and slabs are in it: a walk digs through whole blocks only, and the machines of a
 * base are closed in by the others ({@link DigIns}). The fewest blocks win. They come out one after the other from the outside inwards, each
 * from the cells before it, and stay out until who dug in has come back out ({@link BreakOuts}).
 */
final class WayIn {
    /** The most blocks it takes, and the cells looked at for it. */
    private static final int MOST = 6, LOOKED_AT = 6000;
    /** So many ways are tried on the ground as it would be, each with a search of no more cells than this. */
    private static final int TRIED = 12, WALK = 600;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** The feet cells from outside to the stand, and the blocks to take out, in their order. */
    record Found(List<Cell> route, List<Cell> blocks) {
        Found {
            route = List.copyOf(route);
            blocks = List.copyOf(blocks);
        }
    }

    private record At(Cell cell, Set<Cell> out, int steps) {}

    private final Crew crew;
    private final Body body;
    private final Predicate<Cell> within;
    private final long tick;
    private final Map<Cell, Boolean> comesOut = new HashMap<>();

    private WayIn(Crew crew, Body body, Predicate<Cell> within, long tick) {
        this.crew = crew;
        this.body = body;
        this.within = within;
        this.tick = tick;
    }

    /** The way to one of the {@code stands} through no block but those {@code within}; null when there is none, or a walk finds one by itself. */
    static Found find(Crew crew, Body body, Collection<Cell> stands, Predicate<Cell> within, long tick) {
        Found f = new WayIn(crew, body, within, tick).search(stands);
        return f == null || f.blocks().stream().noneMatch(c -> piece(crew, c)) ? null : f;
    }

    /** A block no walk digs through. */
    private static boolean piece(Crew crew, Cell c) {
        String name = States.parse(crew.board.world().state(c)).name();
        return !TerrainBlocks.BREAKABLE.contains(name) || !crew.board.facts().of(name).fullCube();
    }

    /** The body may take the block out now: one that goes back in as it was, with no water behind it, and that nobody stands on or works at. */
    static boolean comesOut(Crew crew, Body body, Cell c, long tick) {
        if (!crew.openings.removable(c) || crew.guarded().contains(c) || crew.ownedByOther(c) || crew.openings.held().contains(c)) return false;
        if (crew.deferrals.deferred(c, tick) || crew.claims().heldByOther(ClaimKey.cell(c), body.id(), tick) || BreakOut.stoodOn(crew, c)) return false;
        String above = crew.board.world().state(c.offset(0, 1, 0));
        if (above == null || crew.board.facts().of(States.parse(above).name()).gravity()) return false;
        for (int[] d : Openings.FACES) {
            String beside = crew.board.world().state(c.offset(d[0], d[1], d[2]));
            if (beside == null || States.isWet(beside)) return false;
        }
        return crew.reach().harvests(crew.board.world().state(c), body.inventory().counts().keySet());
    }

    private Found search(Collection<Cell> stands) {
        PriorityQueue<At> next = new PriorityQueue<>(Comparator.comparingInt((At a) -> a.out().size()).thenComparingInt(At::steps).thenComparing(At::cell));
        Map<Cell, Integer> best = new HashMap<>();
        for (Cell s : stands) {
            At first = with(new At(s, Set.of(), 0), s, 0, 0);
            if (first == null) continue;
            next.add(first);
            best.put(s, first.out().size());
        }
        Map<Cell, Cell> begun = new HashMap<>();
        for (At a : next) begun.put(a.cell(), a.cell());
        Set<Cell> done = new LinkedHashSet<>();
        Set<Set<Cell>> tried = new HashSet<>();
        while (!next.isEmpty() && done.size() < LOOKED_AT) {
            At a = next.poll();
            if (!done.add(a.cell())) continue;
            if (!a.out().isEmpty() && outside(a)) {
                if (!tried.add(a.out())) continue; // from the next cell it is the same
                if (tried.size() > TRIED) return null;
                Found f = walked(a, begun.get(a.cell()));
                if (f != null) return f;
                continue; // what is beyond it is outside as well
            }
            for (int[] d : SIDES) for (int dy = -1; dy <= 1; dy++) {
                Cell n = a.cell().offset(d[0], dy, d[1]);
                if (done.contains(n)) continue;
                At to = with(a, n, dy, a.steps() + 1);
                if (to == null || best.getOrDefault(n, Integer.MAX_VALUE) <= to.out().size()) continue;
                best.put(n, to.out().size());
                begun.put(n, begun.get(a.cell()));
                next.add(to);
            }
        }
        return null;
    }

    /** As {@code a}, a step on to {@code n}: what is in the way of feet and head there, and over the lower of the two when it is a step up, is out too. */
    private At with(At a, Cell n, int dy, int steps) {
        Set<Cell> out = new LinkedHashSet<>(a.out());
        List<Cell> room = new ArrayList<>(List.of(n, n.offset(0, 1, 0)));
        if (crew.digIns.low(n)) room.set(0, n.offset(0, 2, 0)); // it stands on that, half a block higher
        if (dy != 0) room.add((dy > 0 ? a.cell() : n).offset(0, 2, 0));
        for (Cell c : room) {
            if (out.contains(c) || open(c)) continue;
            if (!within.test(c) || !comesOut.computeIfAbsent(c, k -> comesOut(crew, body, k, tick))) return null;
            out.add(c);
        }
        return out.size() > MOST ? null : new At(n, out, steps);
    }

    private boolean open(Cell c) {
        String s = crew.board.world().state(c);
        return s != null && !States.isSolid(s, crew.board.facts()) && !States.FLUIDS.contains(States.parse(s).name());
    }

    /** As things are somebody of the crew gets there. */
    private boolean outside(At a) {
        Cell c = a.cell();
        return !a.out().contains(c) && !a.out().contains(c.offset(0, 1, 0)) && crew.reach().world().standable(c) && crew.waysOut.from(c, Map.of()) != null;
    }

    /** With the blocks out a walk leads in, and back out. */
    private Found walked(At a, Cell stand) {
        if (!BreakOut.holdsNothing(crew, List.copyOf(a.out()))) return null;
        Map<Cell, String> air = new LinkedHashMap<>();
        for (Cell c : a.out()) air.put(c, BlockState.AIR);
        List<Cell> in = walk(a.cell(), stand, air);
        if (in == null || walk(stand, a.cell(), air) == null) return null;
        List<Cell> order = new ArrayList<>();
        for (Cell c : in) {
            for (int up = 2; up >= 0; up--) {
                Cell block = c.offset(0, up, 0);
                if (up < 2 && a.out().contains(block) && !order.contains(block)) order.add(block);
            }
        }
        for (Cell c : a.out()) if (!order.contains(c)) order.addFirst(c); // over a step
        return new Found(in, order);
    }

    private List<Cell> walk(Cell from, Cell to, Map<Cell, String> air) {
        List<Cell> way = crew.reach().wayOut(from, air, to::equals, WALK,
            c -> Math.abs(c.x() - to.x()) + Math.abs(c.y() - to.y()) + Math.abs(c.z() - to.z()), Set.of());
        return way == null || !way.getLast().equals(to) ? null : way;
    }
}
