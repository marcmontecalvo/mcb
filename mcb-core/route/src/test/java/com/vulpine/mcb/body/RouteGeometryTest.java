package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * What a fall into or onto scaffolding costs: scaffolding does not break it. And the ground under a body in flight: its
 * safe floors, and the hazards it touches.
 */
class RouteGeometryTest {
    private static final Map<String, Object> SCAFFOLD = Map.of("block", "minecraft:scaffolding", "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0, .875, .125, 1, 1, .875)),
            "properties", Map.of("bottom", "false", "distance", "0"));

    /** Stone ground to y 63 and one scaffolding cell at (1, 64, 0). */
    private static RouteGeometry scaffoldOnGround() {
        var world = new TestWorld(-4, 4, 60, 80, -3, 3).fill("minecraft:stone", -4, 4, 60, 63, -3, 3);
        return new RouteGeometry((x, y, z) -> x == 1 && y == 64 && z == 0 ? SCAFFOLD : world.cell(x, y, z));
    }

    private static double damage(int sourceY, int targetY) {
        return scaffoldOnGround().fallDamage(new RouteMotor.Point(0, sourceY, 0), new RouteMotor.Point(1, targetY, 0),
                FallDamage.Body.HEALTHY);
    }

    @Test
    void aSixBlockDropIntoScaffoldingCostsThreePoints() {
        assertEquals(3.0, damage(70, 64));
    }

    @Test
    void aSixBlockDropOntoAScaffoldingTopCostsThreePoints() {
        assertEquals(3.0, damage(71, 65));
    }

    /** Stone to y 63 (its top at 64), lava in place of its top layer from x 2 on, a pit from z 3 on. */
    private static RouteGeometry shore() {
        return new RouteGeometry(new TestWorld(-4, 6, 55, 70, -4, 6).fill("minecraft:stone", -4, 6, 55, 63, -4, 6)
                .lava(2, 6, 63, 63, -4, 2).clear(-4, 6, 55, 63, 3, 6));
    }

    @Test
    void aBodyStandsOnTheSafeFloorsUnderItsCorners() {
        var shore = shore();
        assertEquals(new RouteGeometry.Footing(4, 64), shore.footing(.5, .5, 64, 61));
        assertEquals(new RouteGeometry.Footing(4, 64), shore.footing(.5, .5, 65.2, 61), "from the air above");
        assertEquals(new RouteGeometry.Footing(2, 64), shore.footing(1.8, .5, 65.2, 61), "half over the lava");
        assertEquals(0, shore.footing(3.5, .5, 65.2, 61).corners(), "the stone under lava is no floor");
        assertEquals(0, shore.footing(.5, 4.5, 64, 61).corners(), "a pit");
        assertEquals(0, shore.footing(20.5, .5, 64, 61).corners(), "unknown is no floor");
    }

    private static final Map<String, Object> FIRE = Map.of("block", "minecraft:fire", "fluid", "minecraft:empty",
            "collision_boxes", List.of());

    /** Fire burning on the stone at (0, 64, -3), as an end crystal leaves it on the exit portal, and at these other x. */
    private static RouteGeometry portalFire(Integer... others) {
        var world = new TestWorld(-6, 6, 55, 70, -6, 6).fill("minecraft:stone", -6, 6, 55, 63, -6, 6);
        return new RouteGeometry((x, y, z) -> y == 64 && z == -3 && (x == 0 || List.of(others).contains(x)) ? FIRE : world.cell(x, y, z));
    }

    /** A walk from (x, z) to the middle of the cell at (tx, tz). */
    private static boolean walks(RouteGeometry geometry, double x, double z, int tx, int tz) {
        double dx = tx + .5 - x, dz = tz + .5 - z;
        var pose = new RouteMotor.Pose(x, 64, z, 0, 0, Math.toDegrees(Math.atan2(-dx, dz)), true, 20, false);
        return geometry.safe(pose, new RouteMotor.Point(tx, 64, tz), 64, Math.hypot(dx, dz), false, 3);
    }

    @Test
    void aBodyTouchingFireMayWalkOutOfItAndNoOtherMayWalkIn() {
        var fire = portalFire();
        assertEquals(true, fire.touchesHazard(.96, -2.0, 64, 65.8), "its shoulder is in the fire");
        assertEquals(true, walks(fire, .96, -2.0, 1, -2), "to the middle of its own cell");
        assertEquals(true, walks(fire, .5, -2.5, 0, -1), "out of the middle of it");
        assertEquals(false, walks(fire, .5, -.5, 0, -3), "into it");
        assertEquals(false, walks(fire, .5, -.5, 0, -5), "through it");
    }

    /** A trapdoor open at the back of a cell, 3/16 thick: a bot touched it by 0.02 and stood there for an hour (live tower, January 1). */
    @Test
    void aBodyThatTouchesABlockByAHairMayWalkAwayFromItAndNotIntoIt() {
        var floor = new TestWorld(-6, 6, 55, 70, -6, 6).fill("minecraft:stone", -6, 6, 55, 63, -6, 6);
        Map<String, Object> door = Map.of("block", "minecraft:pale_oak_trapdoor", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 0.1875)));
        var world = new RouteGeometry((x, y, z) -> x == 0 && y == 64 && z == 0 ? door : floor.cell(x, y, z));
        assertEquals(true, walks(world, .5, .4645, 0, 0), "to the middle of its own cell");
        assertEquals(true, walks(world, .5, .4645, 0, 2), "away");
        assertEquals(false, walks(world, .5, .4645, 0, -2), "through it");
        assertEquals(false, walks(world, .5, .3, 0, 0), "deep in it is another matter");
    }

    @Test
    void aBodyInOneFireMayNotWalkThroughTheNext() {
        assertEquals(false, walks(portalFire(2), .5, -2.5, 3, -3));
        assertEquals(true, walks(portalFire(), .5, -2.5, 3, -3), "with the way clear");
    }

    @Test
    void aFloorDeeperThanTheBodyMayDropIsNone() {
        var step = new RouteGeometry(new TestWorld(-2, 2, 55, 70, -2, 2).fill("minecraft:stone", -2, 2, 55, 60, -2, 2));
        assertEquals(new RouteGeometry.Footing(4, 61), step.footing(.5, .5, 64, 61));
        assertEquals(0, step.footing(.5, .5, 64, 61.5).corners());
    }

    @Test
    void aHazardOnTheFloorIsNoFloorAndTouchesTheBodyInItsCells() {
        var fire = new RouteGeometry(new TestWorld(-2, 4, 55, 70, -2, 2).fill("minecraft:stone", -2, 4, 55, 63, -2, 2)
                .fill("minecraft:magma_block", 1, 1, 63, 63, -2, 2).lava(3, 3, 64, 64, -2, 2));
        assertEquals(2, fire.footing(.9, .5, 64, 61).corners(), "magma");
        assertEquals(0, fire.footing(3.5, .5, 65.5, 61).corners(), "lava over stone");
        assertEquals(true, fire.touchesHazard(2.8, .5, 64, 65.8));
        assertEquals(false, fire.touchesHazard(2.8, .5, 65.1, 66.9), "over it");
        assertEquals(false, fire.touchesHazard(2.5, .5, 64, 65.8), "beside it");
    }

    /** Stone floor with the feet at y -60, read only {@code known} blocks up: the awareness ends there. */
    private static RouteGeometry deepFloor(int known) {
        var world = new TestWorld(-4, 4, -64, -50, -4, 4).fill("minecraft:stone", -4, 4, -64, -61, -4, 4);
        return new RouteGeometry((x, y, z) -> y >= -60 + known ? null : world.cell(x, y, z));
    }

    private static RouteMotor.Pose deepPose() {
        return new RouteMotor.Pose(.5, -60, .5, 0, 0, 0, true, 20);
    }

    /** Head room is counted from the feet, not from the world's zero: a walk below y 0 needs two blocks, not sixty. */
    @Test
    void aWalkBelowZeroNeedsOnlyTheBodysOwnHeadRoom() {
        var target = new RouteMotor.Point(0, -60, 1);
        assertEquals(true, deepFloor(2).safe(deepPose(), target, -60, .6, false, 3));
        assertEquals(true, deepFloor(2).safeDiagonal(deepPose(), target, -60, .6, false, 3));
        assertEquals(false, deepFloor(1).safe(deepPose(), target, -60, .6, false, 3));
    }

    @Test
    void aJumpBelowZeroStillNeedsThreeBlocksFromTheTakeOff() {
        var target = new RouteMotor.Point(0, -60, 1);
        assertEquals(true, deepFloor(3).safe(deepPose(), target, -60, .6, true, 3));
        assertEquals(false, deepFloor(2).safe(deepPose(), target, -60, .6, true, 3));
    }

    private static Map<String, Object> block(String id, List<List<Double>> boxes, String fluid) {
        return Map.of("block", id, "fluid", fluid, "collision_boxes", boxes);
    }

    private static boolean stands(Map<String, Object> floor) {
        var world = new TestWorld(-3, 3, 60, 70, -3, 3);
        return new RouteGeometry((x, y, z) -> x == 0 && y == 63 && z == 0 ? floor : world.cell(x, y, z)).standable(new RouteMotor.Point(0, 64, 0));
    }

    /** What a build or a walk may stand on: a top level with the cell's, a stair's upper half too, and no fence. */
    @Test
    void aStairCarriesABodyAndAFenceDoesNot() {
        String dry = "minecraft:empty";
        assertEquals(true, stands(block("minecraft:stone", List.of(List.of(0., 0., 0., 1., 1., 1.)), dry)));
        assertEquals(true, stands(block("minecraft:oak_stairs", List.of(List.of(0., 0., 0., 1., .5, 1.), List.of(.5, .5, 0., 1., 1., 1.)), dry)));
        assertEquals(false, stands(block("minecraft:oak_fence", List.of(List.of(.375, 0., .375, .625, 1.5, .625)), dry)));
        assertEquals(false, stands(block("minecraft:air", List.of(), dry)));
    }

    /** A body off its cell's centre is stopped by the thin block beside it that it would clear from the centre, and by a cell nobody knows. */
    @Test
    void anOffCentreBodyMeetsWhatIsBesideIt() {
        var world = new TestWorld(-3, 3, 60, 70, -3, 3).fill("minecraft:stone", -3, 3, 60, 63, -3, 3);
        var pane = block("minecraft:glass_pane", List.of(List.of(0., 0., .4375, .5625, 1., .5625)), "minecraft:empty");
        var beside = new RouteGeometry((x, y, z) -> x == 1 && y == 64 && z == 0 ? pane : world.cell(x, y, z));
        assertEquals(true, beside.clear(.5, .5, 64, 65.8));
        assertEquals(false, beside.clear(.8, .5, 64, 65.8));
        var edge = new RouteGeometry(world);
        assertEquals(true, edge.clear(3.5, .5, 64, 65.8));
        assertEquals(false, edge.clear(3.8, .5, 64, 65.8), "unknown is not open");
    }

    @Test
    void onlyDryCellsAreEmptyAndOnlyDryWholeBoxesAreFullCubes() {
        var whole = List.of(List.of(0., 0., 0., 1., 1., 1.));
        assertEquals(true, RoutePlanner.empty(block("minecraft:air", List.of(), "minecraft:empty")));
        assertEquals(false, RoutePlanner.empty(block("minecraft:water", List.of(), "minecraft:water")));
        assertEquals(false, RoutePlanner.empty(null));
        assertEquals(true, RoutePlanner.fullDry(block("minecraft:stone", whole, "minecraft:empty")));
        assertEquals(false, RoutePlanner.fullDry(block("minecraft:stone_slab", List.of(List.of(0., 0., 0., 1., .5, 1.)), "minecraft:empty")));
        assertEquals(false, RoutePlanner.fullDry(block("minecraft:oak_leaves", whole, "minecraft:water")));
    }
}
