package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

final class Candidates {
    static final int PATCH = 6;
    /** A body that works further from another than this is not in its way. */
    static final int ELBOW = 7;
    /** How much further a body goes to work away from the others. */
    static final int DETOUR = 12;
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private Candidates() {}

    static boolean near(Cell pos, Cell home) {
        return inRange(pos, home, 24, 6, 12);
    }

    static boolean seenNear(Cell pos, Cell body, int startY, int radius) {
        return inRange(pos, new Cell(body.x(), startY, body.z()), radius, 48, 48);
    }

    private static boolean inRange(Cell pos, Cell centre, double radius, int up, int down) {
        int dy = pos.y() - centre.y();
        return dy >= -down && dy <= up && horizontal(pos, centre) <= radius;
    }

    static boolean sealed(WorldView world, Cell pos, boolean unknownOk) {
        for (int[] face : FACES) {
            String state = world.state(pos.offset(face[0], face[1], face[2]));
            if (state == null ? !unknownOk : wet(state)) return false;
        }
        return true;
    }

    /** The block shows: nothing solid is against one of its faces. What is not loaded shows nothing. */
    static boolean shows(WorldView world, Predicate<String> solid, Cell cell) {
        for (int[] face : FACES) {
            String state = world.state(cell.offset(face[0], face[1], face[2]));
            if (state != null && !solid.test(state)) return true;
        }
        return false;
    }

    static boolean floored(WorldView world, Cell pos, Cell here) {
        if (!pos.equals(here.offset(0, -1, 0))) return true;
        String below = world.state(pos.offset(0, -1, 0));
        return below != null && !BlockState.isAir(below) && !liquid(BlockState.name(below));
    }

    static List<Cell> buriedTops(WorldView world, String block, List<Cell> cells, Cell centre,
                                 double radius, int up, int down) {
        return cells.stream().filter(p -> inRange(p, centre, radius, up, down)).filter(p -> {
            String above = world.state(p.offset(0, 1, 0));
            if (above == null) return false;
            String name = BlockState.name(above);
            return !name.equals(block) && !liquid(name);
        }).sorted(Comparator.comparingDouble(p -> Math.abs(p.y() - centre.y()) + horizontal(p, centre))).toList();
    }

    /** Nearest first, and what has more of the same about it before what stands alone. */
    static List<Cell> byYield(List<Cell> cells, Cell from, int need) { return byYield(cells, from, need, cell -> false); }

    /** The same, where a cell that {@code pits} counts as {@link #DETOUR} further off. */
    static List<Cell> byYield(List<Cell> cells, Cell from, int need, Predicate<Cell> pits) {
        ToDoubleFunction<Cell> away = c -> Math.sqrt(c.distanceSquared(from)) + (pits.test(c) ? DETOUR : 0);
        if (need <= 1) return ranked(cells, away);
        Map<Cell, List<Cell>> patches = new HashMap<>();
        for (Cell cell : cells) patches.computeIfAbsent(patch(cell), ignored -> new ArrayList<>()).add(cell);
        Map<Cell, Double> score = new HashMap<>();
        for (Cell cell : cells) {
            score.put(cell, away.applyAsDouble(cell) / nearby(cell, patches, need));
        }
        return cells.stream().sorted(Comparator.comparingDouble(score::get)).toList();
    }

    private static List<Cell> ranked(List<Cell> cells, ToDoubleFunction<Cell> away) {
        var far = new HashMap<Cell, Double>();
        cells.forEach(cell -> far.put(cell, away.applyAsDouble(cell)));
        return cells.stream().sorted(Comparator.comparingDouble(far::get)).toList();
    }

    /**
     * Taking this block leaves a hole: solid blocks stand on all four sides of it. One in a bank, on a slope or beside
     * what was dug already is open to a side, so flat ground goes layer by layer.
     */
    static boolean pits(WorldView world, Predicate<String> solid, Cell cell) {
        for (int[] face : FACES) {
            if (face[1] != 0) continue;
            String state = world.state(cell.offset(face[0], 0, face[2]));
            if (state != null && !solid.test(state)) return false;
        }
        return true;
    }

    static Cell patch(Cell cell) {
        return new Cell(Math.floorDiv(cell.x(), PATCH), Math.floorDiv(cell.y(), PATCH), Math.floorDiv(cell.z(), PATCH));
    }

    private static int nearby(Cell cell, Map<Cell, List<Cell>> patches, int need) {
        int count = 0;
        Cell centre = patch(cell);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (Cell other : patches.getOrDefault(centre.offset(dx, dy, dz), List.of())) {
                        if (cell.distanceSquared(other) <= PATCH * PATCH && ++count == need) return count;
                    }
                }
            }
        }
        return count;
    }

    private static double horizontal(Cell a, Cell b) {
        return Math.hypot((double) a.x() - b.x(), (double) a.z() - b.z());
    }

    private static boolean wet(String state) {
        var parsed = BlockState.parse(state);
        return liquid(parsed.name()) || "true".equals(parsed.property("waterlogged"));
    }

    private static boolean liquid(String name) {
        return name.equals("minecraft:water") || name.equals("minecraft:lava");
    }
}
