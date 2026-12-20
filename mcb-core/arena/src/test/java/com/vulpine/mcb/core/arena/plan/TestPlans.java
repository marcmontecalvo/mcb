package com.vulpine.mcb.core.arena.plan;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small plans the plan tests share. */
final class TestPlans {
    static final String AIR = "minecraft:air";
    static final String STONE = "minecraft:stone_bricks";
    static final String LAMP = "minecraft:sea_lantern";
    static final String GLASS = "minecraft:glass";

    private TestPlans() {}

    static Plan.Fill fill(int x0, int y0, int z0, int x1, int y1, int z1, String block) {
        return new Plan.Fill(new Cell(x0, y0, z0), new Cell(x1, y1, z1), block);
    }

    static Plan.Fill point(int x, int y, int z, String block) {
        return fill(x, y, z, x, y, z, block);
    }

    /** A tiny sealed room that satisfies every rule (floor top y=3, feet y=4). */
    static Plan good() {
        List<Plan.Fill> fills = new ArrayList<>(List.of(
                fill(0, 0, 0, 23, 11, 31, AIR),
                fill(0, 0, 0, 23, 11, 31, STONE),
                fill(2, 4, 2, 21, 9, 29, AIR),
                fill(8, 4, 2, 15, 9, 5, STONE),
                fill(9, 5, 2, 14, 9, 4, AIR),
                fill(10, 6, 5, 13, 7, 5, GLASS),
                point(10, 4, 3, LAMP),
                point(13, 4, 3, LAMP)));
        for (int x = 2; x < 22; x += 4) {
            for (int z = 2; z < 30; z += 4) {
                if (x >= 8 && x <= 15 && z <= 5) continue;
                fills.add(point(x, 3, z, LAMP));
            }
        }
        Map<String, Plan.Team> teams = new LinkedHashMap<>();
        teams.put("red", new Plan.Team(
                List.of(new Cell(4, 4, 27), new Cell(6, 4, 27), new Cell(8, 4, 27), new Cell(10, 4, 27)),
                new Cell(7, 4, 28)));
        return new Plan(1, "room", new Cell(24, 12, 32), fills, teams, List.of(new Cell(18, 4, 8)),
                new Cell(11, 5, 3), new Plan.Capacity(1, 4, 5), null);
    }

    static Plan withFills(Plan plan, Plan.Fill... extra) {
        List<Plan.Fill> all = new ArrayList<>(plan.fills());
        all.addAll(List.of(extra));
        return plan.withFills(all);
    }

    /** A bare plan with no markers: for grids. */
    static Plan bare(int sx, int sy, int sz, Plan.Fill... fills) {
        return new Plan(1, "t", new Cell(sx, sy, sz), List.of(fills), Map.of(), List.of(), new Cell(0, 1, 0),
                new Plan.Capacity(1, 1, 0), null);
    }

    /** Columns along x, solid up to heights[x] (feet at heights[x] + 1), full across z. */
    static Grid terrain(int z, int sy, int... heights) {
        List<Plan.Fill> fills = new ArrayList<>();
        fills.add(fill(0, 0, 0, heights.length - 1, sy - 1, z - 1, AIR));
        for (int x = 0; x < heights.length; x++) {
            if (heights[x] >= 0) fills.add(fill(x, 0, 0, x, heights[x], z - 1, STONE));
        }
        return Grid.of(bare(heights.length, sy, z, fills.toArray(Plan.Fill[]::new)));
    }
}
