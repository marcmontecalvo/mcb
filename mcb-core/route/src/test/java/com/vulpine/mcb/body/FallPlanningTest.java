package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The planner decides drops by the body's health: what a fall costs, what it leaves, and what adds up. */
class FallPlanningTest {
    private static final RoutePlanner.Node GROUND_START = new RoutePlanner.Node(0, 1, 0);
    private static final FallDamage.Body FULL = FallDamage.Body.HEALTHY;
    private static final String STONE = "minecraft:stone";

    /** Ground stone up to y 0 (standing height 1) over a 13 x 7 patch; room for towers up to y 45. */
    private static TestWorld ground() {
        return new TestWorld(-4, 8, -3, 45, -3, 3).fill(STONE, -4, 8, -3, 0, -3, 3);
    }

    private static RoutePlanner planner(TestWorld world, RoutePlanner.Node start, RoutePlanner.Node goal,
                                        FallDamage.Body body, boolean harmless) {
        return new RoutePlanner(world, start, goal, 0, RoutePlanner.LANDING_MAX, true).withFalls(body, harmless);
    }

    private static double damageAlong(TestWorld world, List<RoutePlanner.Node> route, FallDamage.Body body) {
        var geometry = new RouteGeometry(world);
        double total = 0;
        for (int i = 1; i < route.size(); i++)
            total += geometry.fallDamage(point(route.get(i - 1)), point(route.get(i)), body);
        return total;
    }

    private static RouteMotor.Point point(RoutePlanner.Node n) {
        return new RouteMotor.Point(n.x(), n.y(), n.z());
    }

    private static int[] cell(RoutePlanner.Node n) {
        return new int[]{n.x(), (int) n.y(), n.z()};
    }

    /** The planner never plans a step the motor would refuse. */
    private static void assertShapesAccepted(RoutePlanner.Result result) {
        for (var edit : result.steps())
            assertEquals("", StepShape.refusal(edit.kind(), cell(edit.source()), cell(edit.target()), edit.breaks(),
                    edit.places(), edit.scaffold()), edit.kind() + " " + edit);
    }

    private static double biggestDrop(List<RoutePlanner.Node> route) {
        double most = 0;
        for (int i = 1; i < route.size(); i++) most = Math.max(most, route.get(i - 1).y() - route.get(i).y());
        return most;
    }

    @Test
    void aLowerRoofBesideTheRoofMakesTwoHarmlessDropsInsteadOfOneThatHurts() {
        // Roof stance 7 (x -4..1), lower roof stance 4 only at z -1..1 so a 6-drop off the roof's other edge exists.
        var world = ground().fill(STONE, -4, 1, 1, 6, -3, 3).fill(STONE, 2, 2, 1, 3, -1, 1);
        var result = planner(world, new RoutePlanner.Node(0, 7, 0), new RoutePlanner.Node(5, 1, 0), FULL, false).search(50_000);
        assertEquals("reached", result.status());
        assertTrue(biggestDrop(result.route()) <= 3, "no drop past three: " + result.route());
        assertTrue(result.route().stream().anyMatch(n -> n.x() == 2 && n.y() == 4), "over the lower roof");
        assertEquals(0, damageAlong(world, result.route(), FULL));
    }

    @Test
    void aSheerSixDropIsTakenAtFullHealthAndRefusedWhenItWouldLeaveUnderThreeHearts() {
        var world = ground().fill(STONE, -4, 0, 1, 6, -3, 3);
        var start = new RoutePlanner.Node(0, 7, 0);
        var goal = new RoutePlanner.Node(3, 1, 0);
        var healthy = planner(world, start, goal, FULL, false).search(50_000);
        assertEquals("reached", healthy.status());
        assertEquals(3, damageAlong(world, healthy.route(), FULL));
        assertShapesAccepted(healthy);

        var weak = FULL.withHealth(8);
        var refused = planner(world, start, goal, weak, false);
        assertEquals("unreachable", refused.search(50_000).status());
        assertEquals(1, refused.healthShortfall(), "one more hit point would have let the 3-point fall through");
    }

    @Test
    void aThirtyBlockCliffIsNeverTaken() {
        var world = ground().fill(STONE, -4, 0, 1, 30, -3, 3);
        var planner = planner(world, new RoutePlanner.Node(0, 31, 0), new RoutePlanner.Node(3, 1, 0), FULL, false);
        assertFalse(planner.search(50_000).status().equals("reached"));
    }

    @Test
    void aWaterLandingFifteenHighCostsNothing() {
        var world = ground().fill(STONE, -4, 0, 1, 15, -3, 3).water(1, 8, -1, 0, -3, 3);
        var start = new RoutePlanner.Node(0, 16, 0);
        var goal = new RoutePlanner.Node(4, 1, 0);
        for (var body : List.of(FULL, FULL.withHealth(8))) {
            var result = new RoutePlanner(world, start, goal, 0, RoutePlanner.LANDING_MAX, true)
                    .withMoves(true, true).withFalls(body, false).search(50_000);
            assertEquals("reached", result.status());
            assertTrue(biggestDrop(result.route()) >= 15);
            assertEquals(0, damageAlong(world, result.route(), body));
        }
    }

    @Test
    void fallsAddUpAlongTheRoute() {
        // Two 5-drops (2 points each): each alone leaves 9 - 2 = 7, both leave 9 - 4 = 5 < 6.
        var world = ground().fill(STONE, -4, 0, 1, 10, -3, 3).fill(STONE, 1, 3, 1, 5, -3, 3);
        var start = new RoutePlanner.Node(0, 11, 0);
        var goal = new RoutePlanner.Node(6, 1, 0);
        var nine = planner(world, start, goal, FULL.withHealth(9), false);
        assertFalse(nine.search(50_000).status().equals("reached"), "the route needing both drops is refused");
        assertEquals(1, nine.healthShortfall());
        var ten = planner(world, start, goal, FULL.withHealth(10), false).search(50_000);
        assertEquals("reached", ten.status());
        assertEquals(4, damageAlong(world, ten.route(), FULL));
    }

    @Test
    void aTreeCrownBreaksTheFallIntoAHarmlessDropAndAOnePointOne() {
        // Roof stance 8, crown stance 5 (leaves) at z -1..1, ground beyond: 8->5 is 3, 5->1 is 4 (1 point), 8->1 is 7 (4).
        var world = ground().fill(STONE, -4, 1, 1, 7, -3, 3).fill("minecraft:oak_leaves", 2, 2, 2, 4, -1, 1);
        var result = planner(world, new RoutePlanner.Node(0, 8, 0), new RoutePlanner.Node(5, 1, 0), FULL, false)
                .search(50_000);
        assertEquals("reached", result.status());
        assertTrue(result.route().stream().anyMatch(n -> n.x() == 2 && n.y() == 5), "lands on the leaves first");
        assertEquals(1, damageAlong(world, result.route(), FULL));
    }

    @Test
    void aHarmlessBodyDoesNotOfferAnyDropThatHurts() {
        var world = ground().fill(STONE, -4, 0, 1, 6, -3, 3);
        var planner = planner(world, new RoutePlanner.Node(0, 7, 0), new RoutePlanner.Node(3, 1, 0), FULL, true);
        assertEquals("unreachable", planner.search(50_000).status());
        assertEquals(0, planner.healthShortfall(), "refused for the mode, not for health");
    }

    @Test
    void hayLandingsAreCheaperAndAllowedWhereStoneWouldNotBe() {
        var onStone = ground().fill(STONE, -4, 0, 1, 10, -3, 3);
        var onHay = ground().fill(STONE, -4, 0, 1, 10, -3, 3).fill("minecraft:hay_block", 1, 8, 0, 0, -3, 3);
        var start = new RoutePlanner.Node(0, 11, 0);
        var goal = new RoutePlanner.Node(3, 1, 0);
        var weak = FULL.withHealth(8);
        assertFalse(planner(onStone, start, goal, weak, false).search(50_000).status().equals("reached"));
        var soft = planner(onHay, start, goal, weak, false).search(50_000);
        assertEquals("reached", soft.status());
        assertEquals(1, damageAlong(onHay, soft.route(), weak));
        var hard = planner(onStone, start, goal, FULL, false).search(50_000);
        var cushioned = planner(onHay, start, goal, FULL, false).search(50_000);
        assertTrue(cushioned.cost() < hard.cost());
    }

    @Test
    void breakingAPlankRoofAndFallingIntoTheRoomBelowIsOneStepTheMotorAccepts() {
        // The live roof case: planks at y 72 (standing 73), room air at 70-71, logs at 69.
        var world = new TestWorld(-3, 3, 60, 80, -3, 3).fill("minecraft:oak_log", -3, 3, 60, 69, -3, 3)
                .fill("minecraft:oak_planks", -3, 3, 72, 72, -3, 3);
        var policy = new RoutePlanner.EditPolicy(true, Map.of("minecraft:oak_planks", 20.0), Map.of(), true, false, true,
                3, 64, 64, 3, Set.of(), Set.of(), "minecraft:cobblestone");
        var result = new RoutePlanner(world, new RoutePlanner.Node(0, 73, 0), new RoutePlanner.Node(0, 70, 0), 0, 3, true)
                .withMoves(false, true).withEdits(policy).withFalls(FULL, false).search(50_000);
        assertEquals("reached", result.status());
        var edit = result.steps().get(0);
        assertEquals("downward", edit.kind());
        assertEquals(70, edit.target().y());
        assertShapesAccepted(result);
    }

    @Test
    void everyPlanInThisSuiteIsAShapeTheMotorAccepts() {
        var world = ground().fill(STONE, -4, 0, 1, 6, -3, 3);
        assertShapesAccepted(planner(world, new RoutePlanner.Node(0, 7, 0), new RoutePlanner.Node(3, 1, 0), FULL, false)
                .search(50_000));
    }

    @Test
    void anUnusedFallPolicyDefaultsToAHealthyBody() {
        var world = ground().fill(STONE, -4, 0, 1, 6, -3, 3);
        var result = new RoutePlanner(world, new RoutePlanner.Node(0, 7, 0), new RoutePlanner.Node(3, 1, 0), 0, 6, true)
                .search(50_000);
        assertEquals("reached", result.status());
        assertEquals(GROUND_START.y(), result.route().get(result.route().size() - 1).y());
    }
}
