package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.Assignment.Want;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * A round of the boxes on a wide site: the few that are worth the way for blocks that go in side by side. A load used to be worked out from
 * the cells alone, as many as the bag held, and the way to its boxes was whatever came of it: one bot passed nine boxes in 2,500 ticks for
 * 4, 3, 53, 15, 60, 4, 54, 2 and 1 pieces, and the crew of ten placed 120 blocks in that time (the live tower in the simulator, December 31).
 * A player goes to the box beside the stairs, takes a stack or two of what it has for the room they are at, and leaves the rest for later.
 *
 * @param want what to carry then, as totals, with what the body holds for its work
 * @param from what it takes out of each box, in the order it goes to them
 * @param rate blocks a tick it brings, all ways and the placing with it
 */
record Tour(Map<String, Integer> want, Map<Cell, Map<String, Integer>> from, double rate) {
    static final Tour NONE = new Tour(Map.of(), Map.of(), 0);

    /** A box and what this body may take out of it. */
    record Box(Cell cell, Map<String, Integer> holds) {}

    /** Blocks go in side by side in a wall two storeys high and as wide, and in those next to it. */
    private static final int TOGETHER = 16;
    /**
     * How many such parts round the place a load is for: those next to it, or a stretch of 112 blocks where the boxes are far away. The boxes of a
     * site 240 blocks long stood at one end, and for 40 blocks in one room a bot walked 2,400 ticks (the dome in the simulator, December 31).
     */
    private static final int[] FAR = {1, 3};
    /** The places looked at: those with the most to do. */
    private static final int PLACES = 4;
    /** Ticks a box takes, to stop, open it and go on, and a block of the load to place. */
    private static final double AT_A_BOX = 40, LAID = 10;

    /** How many things it takes out of the boxes. */
    int blocks() {
        return from.values().stream().flatMap(items -> items.values().stream()).mapToInt(Integer::intValue).sum();
    }

    boolean none() {
        return from.isEmpty();
    }

    /**
     * The round that brings the most blocks a tick to one of the places where most of {@code cells} are.
     *
     * @param held what the body carries for work it can do now: it stays in the bag
     * @param fits whether so much of each item, as totals, goes into the bag
     */
    static Tour best(List<Want> cells, Map<String, Integer> held, Cell feet, List<Box> boxes, Predicate<Map<String, Integer>> fits) {
        Map<Cell, List<Want>> parts = new TreeMap<>();
        for (Want w : cells) parts.computeIfAbsent(part(w.cell()), k -> new ArrayList<>()).add(w);
        List<Cell> most = parts.keySet().stream().sorted(Comparator.comparingInt((Cell p) -> -parts.get(p).size())).limit(PLACES).toList();
        Tour best = NONE;
        for (Cell p : most) {
            for (int far : FAR) {
                Map<String, Integer> lacks = new TreeMap<>();
                int visited = 0;
                for (int dx = -far; dx <= far; dx++) for (int dy = -far; dy <= far; dy++) for (int dz = -far; dz <= far; dz++) {
                    List<Want> there = parts.get(p.offset(dx, dy, dz));
                    if (there == null) continue;
                    visited++;
                    for (Want w : there) w.cost().forEach((item, n) -> lacks.merge(item, n, Integer::sum));
                }
                double about = (visited - 1) * TOGETHER / Scout.WALK_BLOCKS_PER_TICK;
                Tour t = round(lacks, held, feet, parts.get(p).getFirst().cell(), about, boxes, fits);
                if (t.rate > best.rate) best = t;
            }
        }
        return best;
    }

    /** {@code about}: ticks to go about the place. One box after the other, each the one that brings most for its way, while the round as a whole gets better by it. */
    private static Tour round(Map<String, Integer> lacks, Map<String, Integer> held, Cell feet, Cell place, double about, List<Box> boxes, Predicate<Map<String, Integer>> fits) {
        Map<String, Integer> want = new LinkedHashMap<>(held), left = new HashMap<>(lacks);
        Map<Cell, Map<String, Integer>> from = new LinkedHashMap<>();
        Cell at = feet;
        double ticks = 0, rate = 0;
        int blocks = 0;
        while (true) {
            Box next = null;
            double most = 0;
            for (Box b : boxes) {
                if (from.containsKey(b.cell())) continue;
                int n = 0;
                for (Map.Entry<String, Integer> e : b.holds().entrySet()) n += Math.min(e.getValue(), left.getOrDefault(e.getKey(), 0));
                double worth = n / (ticks(at, b.cell()) + AT_A_BOX);
                if (worth > most) {
                    most = worth;
                    next = b;
                }
            }
            if (next == null) break;
            Map<String, Integer> with = new LinkedHashMap<>(want), take = take(next, left, with, fits);
            int n = take.values().stream().mapToInt(Integer::intValue).sum();
            double way = ticks + ticks(at, next.cell()) + AT_A_BOX;
            double then = (blocks + n) / (way + ticks(next.cell(), place) + about + LAID * (blocks + n));
            if (then <= rate) break;
            want = with;
            take.forEach((item, k) -> left.merge(item, -k, Integer::sum));
            from.put(next.cell(), take);
            at = next.cell();
            ticks = way;
            blocks += n;
            rate = then;
        }
        return from.isEmpty() ? NONE : new Tour(want, from, rate);
    }

    /** What the bag still takes of what is lacking out of a box, the most of a kind first; it is put into {@code with}. */
    private static Map<String, Integer> take(Box box, Map<String, Integer> left, Map<String, Integer> with, Predicate<Map<String, Integer>> fits) {
        Map<String, Integer> can = new TreeMap<>(), out = new LinkedHashMap<>();
        box.holds().forEach((item, n) -> {
            int k = Math.min(n, left.getOrDefault(item, 0));
            if (k > 0) can.put(item, k);
        });
        for (String item : can.keySet().stream().sorted(Comparator.comparingInt((String i) -> -can.get(i))).toList()) {
            int had = with.getOrDefault(item, 0), low = 0, high = can.get(item);
            while (low < high) {
                int mid = (low + high + 1) / 2;
                with.put(item, had + mid);
                if (fits.test(with)) low = mid;
                else high = mid - 1;
            }
            if (had + low > 0) with.put(item, had + low);
            else with.remove(item);
            if (low > 0) out.put(item, low);
        }
        return out;
    }

    private static double ticks(Cell from, Cell to) {
        return Trips.way(from, to) / Scout.WALK_BLOCKS_PER_TICK;
    }

    private static Cell part(Cell c) {
        return new Cell(Math.floorDiv(c.x(), TOGETHER), Math.floorDiv(c.y(), TOGETHER), Math.floorDiv(c.z(), TOGETHER));
    }
}
