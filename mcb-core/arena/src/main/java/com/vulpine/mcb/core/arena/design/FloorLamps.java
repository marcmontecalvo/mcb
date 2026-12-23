package com.vulpine.mcb.core.arena.design;

import com.vulpine.mcb.core.arena.plan.Grid;
import com.vulpine.mcb.core.arena.plan.Light;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.Walker;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

/** Lights the floor cells a design left dark, with lamps set flush in the floor. */
final class FloorLamps {
    private FloorLamps() {}

    private record Dark(int level, Cell cell) {}

    /**
     * Adds lamps to {@code fills} until every cell a player can stand in has {@code minLevel} block light: the darkest spots
     * first, a few blocks apart. {@code grid} rasterises the fills as they stand.
     */
    static void topUp(List<Plan.Fill> fills, Supplier<Grid> grid, String block, int minLevel, int rounds, String name) {
        for (int round = 0; round < rounds; round++) {
            List<Dark> dark = dark(grid.get(), minLevel);
            if (dark.isEmpty()) return;
            List<Cell> chosen = new ArrayList<>();
            for (Dark d : dark) {
                Cell cell = d.cell();
                if (chosen.stream().allMatch(c -> apart(cell, c))) chosen.add(cell);
            }
            for (Cell c : chosen) {
                Cell floor = new Cell(c.x(), c.y() - 1, c.z());
                fills.add(new Plan.Fill(floor, floor, block));
            }
        }
        throw new IllegalStateException(name + ": could not light every floor cell in " + rounds + " rounds");
    }

    private static boolean apart(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()) > 4 || a.y() != b.y();
    }

    /** The dark standing cells a lamp can go under, darkest first. */
    private static List<Dark> dark(Grid grid, int minLevel) {
        byte[] light = Light.levels(grid);
        List<Dark> dark = new ArrayList<>();
        for (Cell cell : grid.standable(Walker.PLAYER)) {
            int level = light[grid.idx(cell.x(), cell.y(), cell.z())];
            String below = grid.base(cell.x(), cell.y() - 1, cell.z());
            if (level < minLevel && !below.endsWith("stairs") && !below.endsWith("slab")) dark.add(new Dark(level, cell));
        }
        dark.sort(Comparator.comparingInt(Dark::level).thenComparing(Dark::cell));
        return dark;
    }
}
