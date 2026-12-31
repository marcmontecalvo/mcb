package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A box of cells as sensor facts for route tests. Everything inside the box starts as air; outside it a cell is
 * unknown (null), which the planner never plans through, so a scene needs no walls.
 */
final class TestWorld implements RouteGeometry.Reader {
    private static final Map<String, Object> AIR = Map.of("block", "minecraft:air", "fluid", "minecraft:empty",
            "collision_boxes", List.of());
    private final Map<List<Integer>, Map<String, Object>> cells = new HashMap<>();

    TestWorld(int x0, int x1, int y0, int y1, int z0, int z1) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++)
            cells.put(List.of(x, y, z), AIR);
    }

    /** Full cubes of one block over the inclusive box. */
    TestWorld fill(String block, int x0, int x1, int y0, int y1, int z0, int z1) {
        var cube = Map.<String, Object>of("block", block, "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0, 0, 0, 1, 1, 1)));
        return put(cube, x0, x1, y0, y1, z0, z1);
    }

    /** Air again over the inclusive box. */
    TestWorld clear(int x0, int x1, int y0, int y1, int z0, int z1) {
        return put(AIR, x0, x1, y0, y1, z0, z1);
    }

    /** Still water source blocks over the inclusive box. */
    TestWorld water(int x0, int x1, int y0, int y1, int z0, int z1) {
        var water = Map.<String, Object>of("block", "minecraft:water", "fluid", "minecraft:water",
                "collision_boxes", List.of(), "properties", Map.of("level", "0"));
        return put(water, x0, x1, y0, y1, z0, z1);
    }

    /** Still lava source blocks over the inclusive box. */
    TestWorld lava(int x0, int x1, int y0, int y1, int z0, int z1) {
        var lava = Map.<String, Object>of("block", "minecraft:lava", "fluid", "minecraft:lava",
                "collision_boxes", List.of(), "properties", Map.of("level", "0"));
        return put(lava, x0, x1, y0, y1, z0, z1);
    }

    /** A ladder in column (x, z), on its south wall. */
    TestWorld ladder(int x, int y0, int y1, int z) {
        var ladder = Map.<String, Object>of("block", "minecraft:ladder", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0.0, 0.0, 0.8125, 1.0, 1.0, 1.0)), "properties", Map.of("facing", "north"));
        return put(ladder, x, x, y0, y1, z, z);
    }

    /** A bottom slab in one cell. */
    TestWorld slab(int x, int y, int z) {
        return put(Map.of("block", "minecraft:stone_slab", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0.0, 0.0, 0.0, 1.0, 0.5, 1.0))), x, x, y, y, z, z);
    }

    /** A lily pad in one cell (3/32 high). */
    TestWorld lilyPad(int x, int y, int z) {
        return put(Map.of("block", "minecraft:lily_pad", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(1 / 16.0, 0.0, 1 / 16.0, 15 / 16.0, 3 / 32.0, 15 / 16.0))), x, x, y, y, z, z);
    }

    /** The post of a wall or fence in one cell: solid up to half a block over it. */
    TestWorld wall(int x, int y, int z) {
        return put(Map.of("block", "minecraft:diorite_wall", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0.25, 0.0, 0.25, 0.75, 1.5, 0.75))), x, x, y, y, z, z);
    }

    /** A lightning rod lying along z in one cell: a quarter of a block thick, its top 10/16 up. */
    TestWorld rod(int x, int y, int z) {
        return put(Map.of("block", "minecraft:lightning_rod", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0.375, 0.375, 0.0, 0.625, 0.625, 1.0))), x, x, y, y, z, z);
    }

    /** The post of a glass pane with no neighbours: an eighth of a block thick. */
    TestWorld pane(int x, int y, int z) {
        return put(Map.of("block", "minecraft:black_stained_glass_pane", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0.4375, 0.0, 0.4375, 0.5625, 1.0, 0.5625))), x, x, y, y, z, z);
    }

    /** A hopper: a bowl 11/16 up in a rim two sixteenths wide. */
    TestWorld hopper(int x, int y, int z) {
        double floor = 0.6875, in = 0.125, out = 0.875;
        return put(Map.of("block", "minecraft:hopper", "fluid", "minecraft:empty", "collision_boxes", List.of(List.of(0.0, 0.625, 0.0, 1.0, floor, 1.0),
                List.of(0.0, floor, 0.0, in, 1.0, 1.0), List.of(out, floor, 0.0, 1.0, 1.0, 1.0), List.of(in, floor, 0.0, out, 1.0, in),
                List.of(in, floor, out, out, 1.0, 1.0))), x, x, y, y, z, z);
    }

    private TestWorld put(Map<String, Object> facts, int x0, int x1, int y0, int y1, int z0, int z1) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++)
            cells.put(List.of(x, y, z), facts);
        return this;
    }

    @Override
    public Map<String, Object> cell(int x, int y, int z) {
        return cells.get(List.of(x, y, z));
    }
}
