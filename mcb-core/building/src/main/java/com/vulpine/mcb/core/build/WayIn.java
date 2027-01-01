package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.reach.Batch;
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
    /** So far from the blocks that may come out the way is followed: what is further off is outside or is not. */
    private static final int AROUND = 3;
    /** The most blocks it takes, and the cells looked at for it. */
    private static final int MOST = 6, LOOKED_AT = 20_000;
    /** So many ways are tried on the ground as it would be, each with a search of no more cells than this. */
    private static final int TRIED = 12, WALK = 600;
    /** About so many of the stands are looked at each by itself. */
    private static final int APART = 8;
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

    /** The way to one of the {@code stands} through no block but those {@code within}; null when there is none. */
    static Found find(Crew crew, Body body, Collection<Cell> stands, Predicate<Cell> within, long tick) {
        WayIn in = new WayIn(crew, body, within, tick);
        Found f = in.search(stands, LOOKED_AT);
        if (f != null || stands.size() == 1) return f;
        // the way to one stand hides a longer one that leads in to another
        List<Cell> each = stands.stream().sorted().toList();
        int step = Math.max(1, each.size() / APART);
        for (int i = 0; i < each.size() && f == null; i += step) f = in.search(List.of(each.get(i)), LOOKED_AT / APART);
        return f;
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

    private Found search(Collection<Cell> stands, int cells) {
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
        Found oneWay = null; // who gets in there digs himself out as he can
        while (!next.isEmpty() && done.size() < cells) {
            At a = next.poll();
            if (!done.add(a.cell())) continue;
            if (!a.out().isEmpty() && outside(a)) {
                if (!tried.add(a.out())) continue; // from the next cell it is the same
                if (tried.size() > TRIED) return oneWay;
                Found f = walked(a, begun.get(a.cell()), true);
                if (f != null) return f;
                if (oneWay == null) oneWay = walked(a, begun.get(a.cell()), false);
                continue; // what is beyond it is outside as well
            }
            for (int[] d : SIDES) for (int dy = -1; dy <= 1; dy++) {
                Cell n = a.cell().offset(d[0], dy, d[1]);
                if (done.contains(n) || !nearby(n)) continue;
                At to = with(a, n, dy, a.steps() + 1);
                if (to == null || best.getOrDefault(n, Integer.MAX_VALUE) <= to.out().size()) continue;
                best.put(n, to.out().size());
                begun.put(n, begun.get(a.cell()));
                next.add(to);
            }
        }
        return oneWay;
    }

    /** As {@code a}, a step on to {@code n}: what is in the way of feet and head there, and over the lower of the two when it is a step up, is out too. */
    private At with(At a, Cell n, int dy, int steps) {
        Set<Cell> out = new LinkedHashSet<>(a.out());
        List<Cell> room = new ArrayList<>(List.of(n, n.offset(0, 1, 0)));
        if (crew.digIns.low(n)) room.set(0, n.offset(0, 2, 0)); // it stands on that, half a block higher
        if (dy != 0) room.add((dy > 0 ? a.cell() : n).offset(0, 2, 0));
        for (Cell c : room) {
            if (out.contains(c) || open(c) || crew.digIns.climbed(c)) continue;
            if (!within.test(c) || !comesOut.computeIfAbsent(c, k -> comesOut(crew, body, k, tick))) return null;
            out.add(c);
        }
        if (out.size() > MOST || steps > 0 && !footing(n, out)) return null;
        return new At(n, out, steps);
    }

    /** Something to stand on is left there. */
    private boolean footing(Cell feet, Set<Cell> out) {
        Cell under = feet.offset(0, -1, 0);
        if (crew.digIns.low(feet) && !out.contains(feet) || !open(under) && !out.contains(under)) return true;
        String in = crew.board.world().state(feet);
        return in != null && !out.contains(feet) && DigIns.CLIMBED.contains(States.parse(in).name());
    }

    private boolean nearby(Cell c) {
        for (int[] d : Openings.FACES) if (within.test(c.offset(d[0] * AROUND, d[1] * AROUND, d[2] * AROUND))) return true;
        return within.test(c);
    }

    private boolean open(Cell c) {
        String s = crew.board.world().state(c);
        return s != null && !States.isSolid(s, crew.board.facts()) && !States.FLUIDS.contains(States.parse(s).name());
    }

    /** As things are the body gets there. */
    private boolean outside(At a) {
        Cell c = a.cell();
        return !a.out().contains(c) && !a.out().contains(c.offset(0, 1, 0)) && crew.reach().world().standable(c) && crew.waysOut.from(c, Map.of()) != null
            && crew.siteWalks.walk(body.pose().cell(), c) != Batch.NEVER;
    }

    /** Dust of the drawing: it pops off with the block under it, and is laid again once that is back. */
    private boolean dust(Cell c) {
        return crew.board.index(c) >= 0 && "minecraft:redstone_wire".equals(States.parse(crew.board.world().state(c)).name())
            && crew.stock().getOrDefault("minecraft:redstone", 0) > 0;
    }

    /** With the blocks out a walk leads in, and back out if it has to. */
    private Found walked(At a, Cell stand, boolean andBack) {
        if (!BreakOut.holdsNothing(crew, List.copyOf(a.out()), this::dust)) return null;
        Map<Cell, String> air = new LinkedHashMap<>();
        for (Cell c : a.out()) air.put(c, BlockState.AIR);
        List<Cell> in = walk(a.cell(), stand, air);
        if (in == null || andBack && walk(stand, a.cell(), air) == null) return null;
        List<Cell> order = order(in, a.out());
        return order == null ? null : new Found(in, order);
    }

    /** One after the other, each got at from the way as far as it is open by then; null when there is one that is not. */
    private List<Cell> order(List<Cell> route, Set<Cell> blocks) {
        List<Cell> out = new ArrayList<>(), left = new ArrayList<>(blocks);
        Map<Cell, String> air = new LinkedHashMap<>();
        while (!left.isEmpty()) {
            WorkReach then = crew.reach().with(air);
            Cell next = null;
            for (Cell at : route) {
                if (!then.world().standable(at)) break;
                for (Cell c : left) if (next == null && then.check(at, Openings.breaking(c)) == null) next = c;
            }
            if (next == null) return null;
            left.remove(next);
            out.add(next);
            air.put(next, BlockState.AIR);
        }
        return out;
    }

    private List<Cell> walk(Cell from, Cell to, Map<Cell, String> air) {
        List<Cell> way = crew.reach().wayOut(from, air, to::equals, WALK,
            c -> Math.abs(c.x() - to.x()) + Math.abs(c.y() - to.y()) + Math.abs(c.z() - to.z()), Set.of());
        return way == null || !way.getLast().equals(to) ? null : way;
    }
}
