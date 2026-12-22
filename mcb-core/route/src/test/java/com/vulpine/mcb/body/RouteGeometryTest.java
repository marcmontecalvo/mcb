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
}
