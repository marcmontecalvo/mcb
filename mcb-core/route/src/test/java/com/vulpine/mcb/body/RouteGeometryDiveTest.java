package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Submerged stances, eye submersion, escape-to-air distance/steps under deep roofs, and underwater sweep checks. */
class RouteGeometryDiveTest {
    private static final String STONE = "minecraft:stone";

    private static TestWorld deepPool() {
        return new TestWorld(-6, 6, 40, 70, -6, 6)
            .fill(STONE, -6, 6, 40, 63, -6, 6)
            .water(-5, 5, 45, 63, -5, 5);
    }

    @Test
    void submergedStanceAcceptsWaterCellsIncludingPlantsAndRejectsChestsHazardsAndDryGround() {
        var world = new TestWorld(-4, 4, 58, 68, -4, 4)
            .fill(STONE, -4, 4, 58, 59, -4, 4)
            .water(-3, 3, 60, 63, -3, 3);
        // Plant inside water column, waterlogged chest, bubble column, dry chest elsewhere.
        var seagrass = Map.<String, Object>of("block", "minecraft:seagrass", "fluid", "minecraft:water",
            "collision_boxes", List.of());
        var waterloggedChest = Map.<String, Object>of("block", "minecraft:chest", "fluid", "minecraft:water",
            "collision_boxes", List.of(List.of(0.0625, 0.0, 0.0625, 0.9375, 0.875, 0.9375)),
            "properties", Map.of("waterlogged", "true"));
        var bubble = Map.<String, Object>of("block", "minecraft:bubble_column", "fluid", "minecraft:water",
            "collision_boxes", List.of());
        var flowing = Map.<String, Object>of("block", "minecraft:water", "fluid", "minecraft:flowing_water",
            "collision_boxes", List.of(), "properties", Map.of("level", "3"));

        RouteGeometry.Reader reader = (x, y, z) -> {
            if (x == 1 && y == 61 && z == 0) return seagrass;
            if (x == -1 && y == 61 && z == 0) return waterloggedChest;
            if (x == 2 && y == 61 && z == 0) return bubble;
            if (x == -2 && y == 61 && z == 0) return flowing;
            return world.cell(x, y, z);
        };
        var g = new RouteGeometry(reader);

        assertTrue(g.submergedStance(new RouteMotor.Point(0, 61, 0)));
        assertTrue(g.eyeUnderwater(0, 61, 0));
        assertFalse(g.breathable(0, 62, 0));

        // Feet in top water layer y=63 with air head at y=64: still submergedStance, but head is breathable!
        assertTrue(g.submergedStance(new RouteMotor.Point(0, 63, 0)));
        assertFalse(g.eyeUnderwater(0, 63, 0));
        assertTrue(g.breathable(0, 64, 0));

        assertTrue(g.submergedStance(new RouteMotor.Point(1, 61, 0)), "seagrass is swimmable");
        assertTrue(g.submergedStance(new RouteMotor.Point(-2, 61, 0)), "flowing water is swimmable");
        assertFalse(g.submergedStance(new RouteMotor.Point(-1, 61, 0)), "waterlogged chest is solid");
        assertFalse(g.submergedStance(new RouteMotor.Point(2, 61, 0)), "bubble column is hazard");
        assertFalse(g.submergedStance(new RouteMotor.Point(4, 60, 4)), "dry air is not submerged");
        assertFalse(g.submergedStance(new RouteMotor.Point(0, 59, 0)), "solid stone is not swimmable");
        assertFalse(g.submergedStance(new RouteMotor.Point(99, 61, 99)), "unknown cell is not swimmable");
    }

    @Test
    void airEscapeTicksHandlesDeepWaterRoofedShipwreckAndSealedVault() {
        var world = deepPool();
        // 14-block-deep shipwreck cabin at y=49 (floor y=48, roof y=51, walls x=-2..2 z=-2..2, doorway at x=2,y=49..50,z=0).
        world.fill("minecraft:oak_planks", -2, 2, 48, 48, -2, 2)
             .fill("minecraft:oak_planks", -2, 2, 51, 51, -2, 2)
             .fill("minecraft:oak_planks", -2, 2, 49, 50, -2, -2)
             .fill("minecraft:oak_planks", -2, 2, 49, 50, 2, 2)
             .fill("minecraft:oak_planks", -2, -2, 49, 50, -2, 2)
             .fill("minecraft:oak_planks", 2, 2, 49, 50, -2, 2)
             .water(2, 2, 49, 50, 0, 0);
        var g = new RouteGeometry(world);

        // At surface (feet=63, head=64 air): 0 ticks
        assertEquals(0.0, g.airEscapeTicks(0, 63, 0), 1e-9);
        // Open deep water at y=47 (head=48 -> first air at 64 -> 16 blocks up)
        assertEquals(16 * Breath.ASCENT_TICKS_PER_BLOCK, g.airEscapeTicks(-4, 47, 0), 1e-6);

        // Inside 14-block-deep roofed shipwreck cabin (0, 49, 0): must go sideways out doorway at x=2, then up to 64.
        double cabinEscape = g.airEscapeTicks(0, 49, 0);
        assertTrue(Double.isFinite(cabinEscape), "escapes through doorway past old 8-block radius");
        double expected = 3 * Breath.SWIM_TICKS_PER_BLOCK + 14 * Breath.ASCENT_TICKS_PER_BLOCK;
        assertEquals(expected, cabinEscape, 1e-6);

        int[] step = g.surfaceStep(0.5, 50, 0.5);
        assertNotNull(step, "surfaceStep finds exit out of 14-block-deep cabin");
        assertEquals(1, step[0]);
        assertEquals(50, step[1]);
        assertEquals(0, step[2]);

        List<RouteMotor.Point> path = g.surfacePath(0.5, 49, 0.5);
        assertFalse(path.isEmpty(), "surfacePath returns route to air");
        assertEquals(new RouteMotor.Point(0, 49, 0), path.getFirst());
        RouteMotor.Point end = path.getLast();
        assertTrue(g.breathable((int) end.x(), (int) end.y() + 1, (int) end.z()), "path ends with breathable head: " + end);
        assertTrue(path.size() <= 32, "capped for RouteMotor limit");

        // Seal the doorway: now trapped with no breathable escape.
        world.fill("minecraft:oak_planks", 2, 2, 49, 50, 0, 0);
        var sealed = new RouteGeometry(world);
        assertTrue(Double.isInfinite(sealed.airEscapeTicks(0, 49, 0)));
        assertTrue(sealed.surfacePath(0.5, 49, 0.5).isEmpty());
    }

    @Test
    void diveSafeValidatesUnderwaterSweepsAgainstSolidsHazardsAndUnknowns() {
        var world = deepPool().fill(STONE, 1, 1, 55, 57, 0, 0).lava(-2, -2, 55, 57, 0, 0);
        var g = new RouteGeometry(world);

        var poseClear = new RouteMotor.Pose(0.5, 55, 1.5, 0, 0, -90, false, 20, true);
        assertTrue(g.diveSafe(poseClear, new RouteMotor.Point(1, 55, 1), 55, 1.0));

        var poseIntoStone = new RouteMotor.Pose(0.5, 55, 0.5, 0, 0, -90, false, 20, true);
        assertFalse(g.diveSafe(poseIntoStone, new RouteMotor.Point(1, 55, 0), 55, 1.0), "stone blocks sweep");

        var poseIntoLava = new RouteMotor.Pose(-0.5, 55, 0.5, 0, 0, 90, false, 20, true);
        assertFalse(g.diveSafe(poseIntoLava, new RouteMotor.Point(-2, 55, 0), 55, 1.5), "lava blocks sweep");

        var poseIntoUnknown = new RouteMotor.Pose(-5.5, 55, 0.5, 0, 0, 90, false, 20, true);
        assertFalse(g.diveSafe(poseIntoUnknown, new RouteMotor.Point(-7, 55, 0), 55, 1.5), "unknown blocks sweep");
    }
}
