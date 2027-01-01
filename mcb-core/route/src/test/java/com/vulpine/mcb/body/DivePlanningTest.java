package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 3D underwater planning, air budgeting, surface-first routing, air pockets, and impossible-depth refusals. */
class DivePlanningTest {
    private static final String STONE = "minecraft:stone";
    private static final String PLANKS = "minecraft:oak_planks";

    /** Shore at x=-6 (floor y=63 -> standing 64), enclosed ocean pool at x=-5..5, z=-5..5, water up to y=63 down to bedY+1. */
    private static TestWorld ocean(int bedY) {
        return new TestWorld(-7, 6, bedY - 2, 70, -6, 6)
            .fill(STONE, -7, 6, bedY - 2, 63, -6, 6)
            .water(-5, 5, bedY + 1, 63, -5, 5);
    }

    private static RoutePlanner planner(TestWorld world, RoutePlanner.Node start, RoutePlanner.Node goal, Breath.Body breath) {
        return new RoutePlanner(world, start, goal, 0, RoutePlanner.LANDING_MAX, true)
            .withMoves(true, true)
            .withPolicy(true, true, true, true, true, 1)
            .withBreath(breath);
    }

    @Test
    void plansAcrossSurfaceThenDivesStraightToSubmergedGoalPreferringSurfaceOverUnderwaterSwim() {
        var world = ocean(50);
        var start = new RoutePlanner.Node(-6, 64, 0);
        var deepGoal = new RoutePlanner.Node(3, 55, 0);
        var result = planner(world, start, deepGoal, Breath.Body.FULL).search(20_000);
        assertEquals("reached", result.status(), "route: " + result.route());
        assertEquals(deepGoal, result.route().getLast());
        // Surface swim is cheaper than underwater swim, so x=-5..2 should stay at surface y=64 (or y=63) before diving at x=3.
        assertTrue(result.route().stream().anyMatch(n -> n.x() == 2 && n.y() == 64),
            "prefers swimming on surface before diving: " + result.route());
    }

    @Test
    void plansIntoDeepRoofedShipwreckThroughSideDoorway() {
        var world = ocean(48);
        // Shipwreck cabin at x=0..3, z=-1..1, floor y=50, walls y=51..52, roof y=53, doorway at x=0,y=51..52,z=0.
        world.fill(PLANKS, 0, 3, 50, 50, -1, 1)
             .fill(PLANKS, 0, 3, 53, 53, -1, 1)
             .fill(PLANKS, 0, 3, 51, 52, -1, -1)
             .fill(PLANKS, 0, 3, 51, 52, 1, 1)
             .fill(PLANKS, 3, 3, 51, 52, -1, 1)
             .fill(PLANKS, 0, 0, 51, 52, -1, 1)
             .water(0, 0, 51, 52, 0, 0);
        var start = new RoutePlanner.Node(-6, 64, 0);
        var inside = new RoutePlanner.Node(2, 51, 0);
        var result = planner(world, start, inside, Breath.Body.FULL).search(20_000);
        assertEquals("reached", result.status(), "shipwreck route: " + result.route());
        assertTrue(result.route().contains(new RoutePlanner.Node(0, 51, 0)),
            "enters through doorway: " + result.route());
        assertEquals(inside, result.route().getLast());
    }

    @Test
    void plansThroughIntermediateUnderwaterAirPocketToReachDeepGoal() {
        var world = ocean(36);
        // Target is 24 blocks down (y=40), too deep on one breath without air pockets.
        // Build an enclosed underwater air pocket at x=2..3, z=-1..1, floor y=50, dry air y=51..52, roof y=53, doorway x=1,y=51..52,z=0.
        world.fill(STONE, 1, 4, 50, 50, -1, 1)
             .fill(STONE, 1, 4, 53, 53, -1, 1)
             .fill(STONE, 1, 4, 51, 52, -1, -1)
             .fill(STONE, 1, 4, 51, 52, 1, 1)
             .fill(STONE, 4, 4, 51, 52, -1, 1)
             .fill(STONE, 1, 1, 51, 52, -1, 1)
             .water(1, 1, 51, 52, 0, 0)
             .clear(2, 3, 51, 52, 0, 0);
        var start = new RoutePlanner.Node(-6, 64, 0);
        var goal = new RoutePlanner.Node(0, 40, 0);
        var result = planner(world, start, goal, Breath.Body.FULL).search(40_000);
        assertEquals("reached", result.status(), "should refill in underwater air pocket: " + result.route());
        assertTrue(result.route().stream().anyMatch(n -> n.x() >= 2 && n.x() <= 3 && n.y() == 51 && n.z() == 0),
            "must visit air pocket before descending to y=40: " + result.route());
    }

    @Test
    void lowAirReportsAirShortfallRatherThanTooDeep() {
        var world = ocean(48);
        var start = new RoutePlanner.Node(-6, 64, 0);
        var goal = new RoutePlanner.Node(0, 54, 0);
        var p = planner(world, start, goal, Breath.Body.FULL.withAir(100));
        var result = p.search(20_000);
        assertEquals("unreachable", result.status());
        assertTrue(p.airShortfall() > 0, "shortfall expected for 10-deep dive at 100 air, got " + p.airShortfall());
        assertFalse(p.diveTooDeep(), "possible at full air, so not diveTooDeep");
    }

    @Test
    void impossibleDepthWithoutGearSetsDiveTooDeepAndSucceedsWithRespirationOrWaterBreathing() {
        var world = ocean(36);
        var start = new RoutePlanner.Node(-6, 64, 0);
        var goal = new RoutePlanner.Node(0, 40, 0); // 24 blocks down -> > 260 usable ticks without air pocket

        var plain = planner(world, start, goal, Breath.Body.FULL);
        assertEquals("unreachable", plain.search(25_000).status());
        assertEquals(0, plain.airShortfall());
        assertTrue(plain.diveTooDeep());

        var resp3 = new Breath.Body(300, 300, 3.0, false, 0);
        var respPlan = planner(world, start, goal, resp3);
        assertEquals("reached", respPlan.search(25_000).status());

        var wb = Breath.Body.from(300, 300, 0,
            Vitals.FULL.withEffects(List.of(new Vitals.Effect("minecraft:water_breathing", 0, -1))));
        var wbPlan = planner(world, start, goal, wb);
        assertEquals("reached", wbPlan.search(25_000).status());
    }

    @Test
    void deeplySubmergedBodyWithLowAirStillPlansEscapeUpToSurfaceAndShore() {
        var world = ocean(45);
        var start = new RoutePlanner.Node(0, 49, 0); // 15 blocks deep
        var shore = new RoutePlanner.Node(-6, 64, 0);
        var lowAir = Breath.Body.FULL.withAir(120); // less than remaining reserve + ascent, MUST still escape up!
        var result = planner(world, start, shore, lowAir).search(20_000);
        assertEquals("reached", result.status(), "escaping toward air must never be blocked: " + result.route());
        assertEquals(shore, result.route().getLast());
    }

    @Test
    void diveWorksWithEditsAndDigAwareHeuristicEnabled() {
        var world = ocean(52);
        var policy = new RoutePlanner.EditPolicy(true, Map.of(STONE, 20.0), Map.of(), false, false, false,
            3, 64, 64, 0, Set.of(), Set.of(), STONE, List.of(STONE), Map.of(), 0);
        var result = new RoutePlanner(world, new RoutePlanner.Node(-6, 64, 0), new RoutePlanner.Node(2, 55, 0),
            0, RoutePlanner.LANDING_MAX, true)
            .withMoves(true, true)
            .withPolicy(true, true, true, true, true, 4)
            .withBreath(Breath.Body.FULL)
            .withEdits(policy)
            .search(20_000);
        assertEquals("reached", result.status(), "dive with edits: " + result.route());
        assertTrue(result.steps().isEmpty(), "pure open ocean needs no block edits");
    }

    /**
     * An underwater place is reached a second time at a higher cost if more air is left then. A hole of air beyond it once led back to it, so that each
     * was the other's way there, and whoever followed that way went round for ever (live tower, January 1; here the maze of seed 83).
     */
    @Test
    void aHoleOfAirBeyondAPlaceIsNoWayToIt() {
        for (int seed = 80; seed < 90; seed++) {
            var planner = maze(seed);
            var result = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(30), () -> planner.search(20_000), "seed " + seed);
            assertTrue(result.route().size() < 400, "seed " + seed + ": " + result.route().size());
        }
    }

    /** A flooded cellar with rocks in the water and holes of air here and there. */
    private static RoutePlanner maze(int seed) {
        var random = new java.util.Random(seed);
        var world = ocean(44);
        for (int i = 0; i < 260; i++) {
            int x = random.nextInt(11) - 5, y = 45 + random.nextInt(18), z = random.nextInt(11) - 5;
            world.fill(STONE, x, Math.min(5, x + random.nextInt(3)), y, y, z, Math.min(5, z + random.nextInt(3)));
        }
        for (int i = 0; i < 12; i++) {
            int x = random.nextInt(11) - 5, y = 45 + random.nextInt(16), z = random.nextInt(11) - 5;
            world.clear(x, x, y, y + 1, z, z);
        }
        var goal = new RoutePlanner.Node(random.nextInt(11) - 5, 45, random.nextInt(11) - 5);
        return planner(world, new RoutePlanner.Node(-6, 64, 0), goal, Breath.Body.FULL.withAir(120 + random.nextInt(180)))
            .withEdits(new RoutePlanner.EditPolicy(true, Map.of(STONE, 20.0), Map.of(), false, false, false,
                3, 64, 64, 0, Set.of(), Set.of(), STONE, List.of(STONE), Map.of(), 0));
    }
}
