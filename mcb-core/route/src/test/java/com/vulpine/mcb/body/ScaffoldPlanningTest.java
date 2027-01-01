package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ScaffoldPlanningTest {
    // The stable shapes are sensed even when the collision context lets a body walk inside.
    private static final Map<String, Object> SCAFFOLD = Map.of(
            "block", "minecraft:scaffolding", "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0, .875, .125, 1, 1, .875)),
            "properties", Map.of("bottom", "false", "distance", "0"));

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void levelWalkThroughGroundScaffoldingUsesTheFloor(boolean shapes) {
        var world = new TestWorld(-8, 2, 0, 6, -2, 2)
                .fill("minecraft:stone", -8, 2, 0, 0, -2, 2)
                .fill("minecraft:stone", -4, -2, 1, 2, -2, -1)
                .fill("minecraft:stone", -4, -2, 1, 2, 1, 2);
        RouteGeometry.Reader cells = (x, y, z) -> y == 1 && z == 0 && x >= -4 && x <= -2
                ? SCAFFOLD : world.cell(x, y, z);
        var start = new RoutePlanner.Node(0, 1, 0);
        var goal = new RoutePlanner.Node(-7, 1, 0);
        var result = new RoutePlanner(cells, start, goal, 0, 3, true)
                .withPolicy(true, true, shapes, true, true, 1).search(2_000);

        assertEquals("reached", result.status());
        assertTrue(result.route().stream().allMatch(n -> n.y() == 1 && n.z() == 0),
                () -> "level walk through the scaffold corridor: " + result.route());
    }

    private static final Map<String, Object> CAULDRON = Map.of("block", "minecraft:cauldron", "fluid", "minecraft:empty", "collision_boxes", List.of(List.of(0, 0, 0, 1, .25, 1),
            List.of(0, .25, 0, .125, 1, 1), List.of(.875, .25, 0, 1, 1, 1), List.of(.125, .25, 0, .875, 1, .125), List.of(.125, .25, .875, .875, 1, 1)));

    /** From x {@code from} to 3 along a bench with a cauldron let into it at 2 and {@code over} the third block up on both sides of that. */
    private static boolean past(Map<String, Object> over, double y, int from) {
        var world = new TestWorld(0, 4, 0, 7, 0, 0).fill("minecraft:stone", 0, 4, 0, 1, 0, 0);
        RouteGeometry.Reader cells = (x, h, z) -> x == 2 && h == 1 && z == 0 ? CAULDRON : over != null && x != 2 && h == 3 && z == 0 ? over : world.cell(x, h, z);
        var result = new RoutePlanner(cells, new RoutePlanner.Node(from, y, 0), new RoutePlanner.Node(3, 2, 0), 0, 3, true)
                .withPolicy(true, true, true, true, true, 1).search(2_000);
        return result.status().equals("reached");
    }

    /** Over its rim a jump of less than a block gets a body out again. In the giant base the one way out of an aisle goes over composters (December 31). */
    @Test
    void theWayGoesThroughACauldron() {
        assertTrue(past(null, 2, 1));
        assertTrue(past(null, 1.25, 2));
    }

    /** Down into a cauldron is a step, and where there is no room to jump over its rim there is none out: two bots of the tower sat in one for good (live, December 31). */
    @Test
    void noWayGoesIntoACauldronThereIsNoneOutOf() {
        var hatch = Map.<String, Object>of("block", "minecraft:spruce_trapdoor", "fluid", "minecraft:empty", "collision_boxes", List.of(List.of(0, .8125, 0, 1, 1, 1)));
        assertFalse(past(hatch, 1.25, 2));
        assertFalse(past(hatch, 2, 1));
    }

    /**
     * On a comparator, two sixteenths up, under a ceiling too low to jump: into the scaffolding beside it is a step on the level, the only one there is.
     * A bot of the giant base was let go there six times (December 31).
     */
    @Test
    void fromAThinFloorUnderALowCeilingABodyGetsIntoTheScaffoldingBeside() {
        var world = new TestWorld(0, 4, 0, 8, 0, 3).fill("minecraft:stone", 0, 4, 0, 4, 0, 3).clear(1, 1, 1, 2, 1, 1).clear(2, 2, 1, 4, 1, 1);
        var comparator = Map.<String, Object>of("block", "minecraft:comparator", "fluid", "minecraft:empty", "collision_boxes", List.of(List.of(0, 0, 0, 1, .125, 1)));
        RouteGeometry.Reader cells = (x, y, z) -> x == 2 && z == 1 && y >= 1 && y <= 4 ? SCAFFOLD : x == 1 && y == 1 && z == 1 ? comparator : world.cell(x, y, z);
        var result = new RoutePlanner(cells, new RoutePlanner.Node(1, 1.125, 1), new RoutePlanner.Node(4, 5, 1), 0, 3, true)
                .withPolicy(true, true, true, true, true, 1).search(2_000);
        assertEquals("reached", result.status());
        assertEquals(new RoutePlanner.Node(2, 1, 1), result.route().get(1), () -> String.valueOf(result.route()));
    }

    /**
     * In scaffolding under a ceiling two blocks over its foot a body climbs a fifth of a block and no more: the ledge beside it, a block up, is got at from
     * where the ceiling ends. Every plan went up there, and two bots of the base pressed against it for 16,000 ticks (live, December 31).
     */
    @Test
    void underALowCeilingNoStepLeadsUpOutOfScaffolding() {
        var world = new TestWorld(0, 9, 0, 7, 0, 4).fill("minecraft:stone", 0, 9, 0, 7, 0, 4)
                .clear(1, 8, 1, 2, 2, 2).clear(1, 8, 2, 4, 1, 1).clear(8, 8, 3, 5, 2, 2);
        RouteGeometry.Reader cells = (x, y, z) -> x == 1 && z == 2 && (y == 1 || y == 2) ? SCAFFOLD : world.cell(x, y, z);
        var result = new RoutePlanner(cells, new RoutePlanner.Node(1, 1, 2), new RoutePlanner.Node(3, 2, 1), 0, 3, true)
                .withPolicy(true, true, true, true, true, 1).search(2_000);
        assertEquals("reached", result.status());
        assertEquals(new RoutePlanner.Node(2, 1, 2), result.route().get(1), () -> String.valueOf(result.route()));
    }

    /** Out of scaffolding onto stairs that hang upside down, a floor like any other: the two bots' corridor was laid with them. */
    @Test
    void outOfScaffoldingABodyGetsOntoAFloorOfStairs() {
        var world = new TestWorld(0, 9, 0, 7, 0, 4).fill("minecraft:stone", 0, 9, 0, 7, 0, 4).clear(1, 8, 1, 2, 2, 2);
        var stairs = Map.<String, Object>of("block", "minecraft:stone_brick_stairs", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0, .5, 0, 1, 1, 1), List.of(0, 0, .5, 1, .5, 1)));
        RouteGeometry.Reader cells = (x, y, z) -> x == 1 && z == 2 && (y == 1 || y == 2) ? SCAFFOLD : y == 0 ? stairs : world.cell(x, y, z);
        var result = new RoutePlanner(cells, new RoutePlanner.Node(1, 1, 2), new RoutePlanner.Node(6, 1, 2), 0, 3, true)
                .withPolicy(true, true, true, true, true, 1).search(2_000);
        assertEquals("reached", result.status());
    }

    /** From the bowl of a hopper a body steps onto its rim and jumps from there: a full block over the hopper is no wall (giant base, December 31). */
    @Test
    void outOfAHopperABodyGetsOntoTheBlockBeside() {
        var world = new TestWorld(0, 4, 0, 7, 0, 2).fill("minecraft:stone", 0, 4, 0, 2, 0, 2).clear(1, 1, 1, 2, 1, 1).hopper(1, 1, 1);
        var result = new RoutePlanner(world, new RoutePlanner.Node(1, 1.6875, 1), new RoutePlanner.Node(4, 3, 1), 0, 3, true)
                .withPolicy(true, true, true, true, true, 1).search(2_000);
        assertEquals("reached", result.status());
    }

    /**
     * In a pit whose only way out is a scaffolding column five bots stood on the shut fence gate beside its foot, a block and a half high, and were held
     * to be nowhere: the planner opens gates, and what it opens has no top (live base, December 31).
     */
    @Test
    void fromAFenceGateABodyGetsIntoTheScaffoldingBeside() {
        var world = new TestWorld(0, 4, 0, 8, 0, 3).fill("minecraft:stone", 0, 4, 0, 4, 0, 3).clear(1, 2, 2, 4, 1, 1).clear(1, 1, 1, 1, 1, 1);
        var gate = Map.<String, Object>of("block", "minecraft:spruce_fence_gate", "fluid", "minecraft:empty",
                "collision_boxes", List.of(), "properties", Map.of("open", "false", "facing", "north"));
        RouteGeometry.Reader cells = (x, y, z) -> x == 2 && z == 1 && y >= 2 && y <= 4 ? SCAFFOLD : x == 1 && y == 1 && z == 1 ? gate : world.cell(x, y, z);
        var result = new RoutePlanner(cells, new RoutePlanner.Node(1, 2.5, 1), new RoutePlanner.Node(4, 5, 1), 0, 3, true)
                .withPolicy(true, true, true, true, true, 1).search(2_000);
        assertEquals("reached", result.status());
    }

    /**
     * Beside the rod of a brewing stand a body stands on its base, an eighth of a block high: no place to walk to, but it gets off it again. A bot of the
     * tower was held to be nowhere there and left the crew (live, January 1).
     */
    @Test
    void fromTheFootOfABrewingStandABodyGetsOffAgain() {
        var stand = Map.<String, Object>of("block", "minecraft:brewing_stand", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(.0625, 0, .0625, .9375, .125, .9375), List.of(.4375, 0, .4375, .5625, .875, .5625)));
        for (int floor = 0; floor <= 1; floor++) { // beside it the floor is as high as what it stands on, or a block lower
            var world = new TestWorld(0, 4, 0, 7, 0, 0).fill("minecraft:stone", 0, 4, 0, floor, 0, 0).fill("minecraft:stone", 0, 0, 0, 1, 0, 0);
            RouteGeometry.Reader cells = (x, y, z) -> x == 0 && y == 2 && z == 0 ? stand : world.cell(x, y, z);
            var result = new RoutePlanner(cells, new RoutePlanner.Node(0, 2.125, 0), new RoutePlanner.Node(3, floor + 1, 0), 0, 3, true)
                    .withPolicy(true, true, true, true, true, 1).search(2_000);
            assertEquals("reached", result.status(), "floor " + floor);
        }
    }

    @Test
    void thePlateIsTheBottomStateAndNothingInferred() {
        var plated = Map.<String, Object>of("block", "minecraft:scaffolding", "collision_boxes", List.of(),
                "properties", Map.of("bottom", "true", "distance", "1"));
        var stateless = Map.<String, Object>of("block", "minecraft:scaffolding", "collision_boxes", List.of());
        var stone = Map.<String, Object>of("block", "minecraft:stone", "properties", Map.of("bottom", "true"));
        RouteGeometry.Reader cells = (x, y, z) -> switch (x) {
            case 0 -> plated;
            case 1 -> SCAFFOLD;
            case 2 -> stateless;
            case 3 -> stone;
            default -> null;
        };
        var geometry = new RouteGeometry(cells);
        assertTrue(geometry.scaffoldPlate(new RouteMotor.Point(0, 0, 0)));
        assertFalse(geometry.scaffoldPlate(new RouteMotor.Point(1, 0, 0)));
        assertFalse(geometry.scaffoldPlate(new RouteMotor.Point(2, 0, 0)));
        assertFalse(geometry.scaffoldPlate(new RouteMotor.Point(3, 0, 0)));
        assertFalse(geometry.scaffoldPlate(new RouteMotor.Point(4, 0, 0)));
    }

    /** A hanging cell's bottom plate holds a body that steps off beside it, sneaking too: no fall goes through it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void noFallGoesThroughAHangingScaffoldsPlate(boolean shapes) {
        // A platform at stance 3; beside it a hanging cell at 3 in the column the body would fall down to stance 1.
        var world = new TestWorld(0, 2, 0, 8, 0, 0)
                .fill("minecraft:stone", 0, 2, 0, 0, 0, 0)
                .fill("minecraft:stone", 0, 0, 1, 2, 0, 0);
        var hanging = Map.<String, Object>of("block", "minecraft:scaffolding", "fluid", "minecraft:empty",
                "collision_boxes", List.of(), "properties", Map.of("bottom", "true", "distance", "1"));
        RouteGeometry.Reader cells = (x, y, z) -> x == 1 && y == 3 && z == 0 ? hanging : world.cell(x, y, z);
        var start = new RoutePlanner.Node(0, 3, 0);
        var result = new RoutePlanner(cells, start, new RoutePlanner.Node(1, 1, 0), 0, 3, true)
                .withPolicy(true, true, shapes, true, true, 1).search(2_000);

        for (int i = 1; i < result.route().size(); i++) {
            var from = result.route().get(i - 1);
            var to = result.route().get(i);
            assertTrue(to.x() != 1 || to.y() >= 3 || from.y() < 3, () -> "through the plate: " + result.route());
        }
    }

    @Test
    void emptyHandedBodyStandingOnTopOfScaffoldingColumnIsNotProvablyUnreachable() {
        var world = new TestWorld(-4, 8, -2, 8, -4, 4).fill("minecraft:stone", 0, 4, 0, 0, 0, 0);
        var noBoxScaffold = Map.<String, Object>of("block", "minecraft:scaffolding", "fluid", "minecraft:empty",
                "collision_boxes", List.of(), "properties", Map.of("bottom", "false", "distance", "0"));
        RouteGeometry.Reader cells = (x, y, z) -> x == 0 && z == 0 && (y == 1 || y == 2) ? noBoxScaffold : world.cell(x, y, z);
        var start = new RoutePlanner.Node(0, 3, 0);
        var goal = new RoutePlanner.Node(4, 1, 0);
        var result = new RoutePlanner(cells, start, goal, 0, 3, true)
                .withMoves(true, true)
                .withClimb(true)
                .withPolicy(true, true, true, true, true, 1)
                .search(2_000);

        assertEquals("reached", result.status(), () -> "expected reached from scaffold top: " + result);
    }
}
