package com.vulpine.mcb.core.arena.design;

import static com.vulpine.mcb.core.arena.design.Palette.mc;

import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.function.IntUnaryOperator;

/**
 * A long hall with a colonnade, side aisles and a raised dais at each end. Red holds the west dais, blue the east (or
 * one co-op group uses both); thirty mobs come from the aisles and are funnelled through the colonnade gaps into the
 * nave.
 */
final class Hall {
    static final String DESCRIPTION = "A long hall with a colonnade, side aisles and a raised dais at each end.";

    private Hall() {}

    static Plan plan(int pillarsPerRow) {
        String wall = mc("stone_bricks"), floor = mc("deepslate_tiles"), trim = mc("chiseled_stone_bricks");
        String mossy = mc("mossy_stone_bricks"), lamp = mc("sea_lantern");
        String beam = mc("stripped_dark_oak_log[axis=z]"), stairs = mc("stone_brick_stairs");
        String rug = mc("red_terracotta"), edge = mc("yellow_terracotta");
        Builder b = new Builder("hall", new Cell(67, 15, 43));
        int top = b.top();
        IntUnaryOperator mirror = x -> 66 - x;

        b.shell(wall, 2, 2, 2, 64, top, 40);
        b.box(2, 1, 2, 64, 1, 40, floor);
        b.box(10, 1, 20, 56, 1, 22, rug);
        b.box(10, 1, 19, 56, 1, 19, edge);
        b.box(10, 1, 23, 56, 1, 23, edge);
        b.band(4, mossy, 1);
        b.band(top - 1, trim, 1);

        TreeSet<Integer> cols = new TreeSet<>();
        for (int i = 0; i < pillarsPerRow; i++) {
            int x = 14 + 8 * i;
            cols.add(x);
            cols.add(65 - x);
        }
        for (int x : cols) {
            b.box(x, top, 2, x + 1, top, 40, beam);
            for (int z : new int[] {10, 31}) b.pillar(x, z, 2, top - 1, wall, new int[] {4, 8}, lamp);
        }

        // raised dais at each end, 19 wide, with a full-width ramp
        for (int side = 0; side < 2; side++) {
            IntUnaryOperator fx = side == 0 ? x -> x : mirror;
            b.box(fx.applyAsInt(2), 2, 12, fx.applyAsInt(9), 3, 30, wall);
            b.box(fx.applyAsInt(3), 3, 13, fx.applyAsInt(8), 3, 29, floor);
            b.stairRamp(fx.applyAsInt(11), 12, side == 0 ? "west" : "east", 19, 2, 1, wall, stairs);
            String color = side == 0 ? "red" : "blue";
            b.box(fx.applyAsInt(3), 3, 14, fx.applyAsInt(7), 3, 28, mc(color + "_terracotta"));
            b.box(fx.applyAsInt(3), 3, 13, fx.applyAsInt(8), 3, 13, edge);
            b.box(fx.applyAsInt(3), 3, 29, fx.applyAsInt(8), 3, 29, edge);
            List<Cell> pads = new ArrayList<>();
            for (int x : new int[] {4, 7}) {
                for (int z : new int[] {15, 18, 21, 24, 27}) pads.add(new Cell(fx.applyAsInt(x), 4, z));
            }
            b.team(color, pads, new Cell(fx.applyAsInt(9), 4, 21));
            for (int z : new int[] {14, 21, 28}) b.banner(fx.applyAsInt(2), 8, z, color, side == 0 ? "east" : "west");
        }

        // the nave: a low central stage and cover either side of the rug
        b.box(29, 2, 17, 37, 2, 25, trim);
        b.box(31, 2, 19, 35, 2, 23, floor);
        b.scatter(new int[][] {{30, 18}, {36, 18}, {30, 24}, {36, 24}, {33, 21}}, 2, lamp);
        for (int x : new int[] {20, mirror.applyAsInt(20)}) {
            b.lowWall(x, 14, x, 18, 2, mossy, 2);
            b.lowWall(x, 24, x, 28, 2, mossy, 2);
        }
        for (int x : new int[] {25, mirror.applyAsInt(25)}) b.lowWall(x, 19, x, 23, 2, mossy, 1);

        for (int[] c : new int[][] {{18, 2, 5}, {48, 2, 5}, {18, 2, 37}, {33, 2, 37}, {48, 2, 37}}) {
            b.spawnPad(new Cell(c[0], c[1], c[2]), trim, lamp);
        }

        b.galleryNorth(33, 6, 6, 3, wall);
        List<int[]> lanterns = new ArrayList<>();
        for (int x = 12; x < 56; x += 6) for (int z : new int[] {4, 14, 28, 38}) lanterns.add(new int[] {x, z});
        b.hangLanterns(lanterns.toArray(int[][]::new), top - 1);
        b.ensureLight(lamp);
        return b.toPlan(new Plan.Capacity(2, 10, 30));
    }
}
