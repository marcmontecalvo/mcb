package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The dig estimate must price a rise as what it takes. Run 20261201T013615057221Z: it dug into the lake beside a cave
 * and swam up, jumped up open shafts and walked on air, so every search for the surface spent its 10000 nodes.
 */
class ClimbEstimateTest {
    private static final int TOP = 24;

    /** A block of rock with its top at TOP, open sky over it, and a cave 13 x 3 x 13 at y 1 in its middle. */
    private static TestWorld hill() {
        return new TestWorld(-24, 24, -2, TOP + 8, -24, 24)
                .fill("minecraft:stone", -24, 24, -2, TOP - 1, -24, 24)
                .clear(-6, 6, 1, 3, -6, 6);
    }

    private static RoutePlanner planner(TestWorld world, Node start, Node goal, int supply, Set<Long> keep) {
        return planner(world, start, goal, supply, 0, keep);
    }

    private static RoutePlanner planner(TestWorld world, Node start, Node goal, int supply, int scaffolding,
            Set<Long> keep) {
        var policy = new RoutePlanner.EditPolicy(true, Map.of("minecraft:stone", 20.0), Map.of(), supply > 0, supply > 0,
                supply > 0, 3, 300, 300, supply, keep, Set.of(), "minecraft:cobblestone",
                List.of("minecraft:cobblestone"), Map.of(), scaffolding);
        return new RoutePlanner(world, start, goal, 0, RoutePlanner.LANDING_MAX, true)
                .withMoves(true, true).withClimb(true).withGaps(2).withPolicy(true, true, true, true, true, 4)
                .withEdits(policy);
    }

    private static RoutePlanner.Result reached(TestWorld world, Node goal, int cap) {
        return reached(planner(world, new Node(0, 1, 0), goal, 196, Set.of()), cap);
    }

    private static RoutePlanner.Result reached(RoutePlanner planner, int cap) {
        var r = planner.search(10_000);
        assertEquals("reached", r.status(), () -> "expanded " + r.expanded());
        assertTrue(r.expanded() <= cap, () -> "expanded " + r.expanded());
        return r;
    }

    @Test
    void aLakeBesideTheCaveIsNotTheWayUp() {
        // No edit cuts a block with water beside it, so the lake's floor and walls stay shut.
        reached(hill().water(9, 14, 5, TOP - 1, -8, 8), new Node(16, TOP, 0), 500);
    }

    @Test
    void aFloodedShaftIsNotDivedInto() {
        // Open to the cave at its foot, but the search has no move under water from a dry stance.
        reached(flooded(), new Node(0, TOP, 10), 500);
    }

    @Test
    void aBodyUnderWaterSwimsUp() {
        assertTrue(reached(planner(flooded(), new Node(0, 1, 8), new Node(0, TOP, 10), 196, Set.of()), 100)
                .steps().isEmpty());
    }

    private static TestWorld flooded() {
        return hill().clear(0, 0, 1, 2, 7, 7).water(0, 0, 1, TOP - 1, 8, 8);
    }

    @Test
    void anOpenShaftIsClimbedByStairNotByAir() {
        reached(hill().clear(-1, 1, 1, TOP - 1, -1, 1), new Node(10, TOP, 0), 500);
    }

    @Test
    void aWideShaftHighAboveTheFloorIsNotWalkedAcrossOnAir() {
        // A chamber over the cave: its far ledge is level with the near one and eight cells of air away.
        reached(hill().clear(-6, 6, 4, 18, -4, 4).clear(7, 12, 14, 18, -4, 4), new Node(12, TOP, 0), 500);
    }

    @Test
    void withNothingToPlaceTheClimbIsCutFromTheRock() {
        var r = reached(planner(hill(), new Node(0, 1, 0), new Node(10, TOP, 0), 0, Set.of()), 500);
        assertTrue(r.steps().stream().allMatch(e -> e.places().isEmpty()));
    }

    @Test
    void aGapOfTwoIsStillJumped() {
        // The estimate flies over two cells with no floor, as the search does: no bridge, no detour.
        var world = new TestWorld(-4, 12, -8, 8, -2, 2)
                .fill("minecraft:stone", -4, 3, -8, 0, -2, 2).fill("minecraft:stone", 6, 12, -8, 0, -2, 2);
        var r = reached(planner(world, new Node(0, 1, 0), new Node(10, 1, 0), 64, Set.of()), 40);
        assertTrue(r.steps().isEmpty(), () -> "edits " + r.steps());
    }

    @Test
    void aLadderLiftsTheBodyWithoutABlock() {
        var ladder = hill().clear(0, 0, 1, TOP - 1, 8, 8).clear(0, 0, 1, 2, 7, 7)
                .fill("minecraft:stone", 0, 0, 1, TOP - 1, 9, 9).ladder(0, 1, TOP - 1, 8);
        assertTrue(reached(ladder, new Node(0, TOP, 10), 100).steps().isEmpty());
    }

    @Test
    void theRockOverAOneDeepPoolIsTheWayOut() {
        // Water never rises into a cut, so the lid over the pool is cut and the body wades through under it: the only
        // way out of a cave in rock the rules keep. Priced as a wall, the search floods the cave behind the start first.
        var world = new TestWorld(-24, 24, -2, 8, -24, 24).fill("minecraft:bedrock", -24, 24, -2, 7, -24, 24)
                .clear(-20, 0, 1, 3, -20, 20).clear(1, 12, 1, 3, 0, 0)
                .fill("minecraft:stone", 4, 4, 2, 2, 0, 0).fill("minecraft:bedrock", 4, 4, 3, 3, 0, 0)
                .water(4, 4, 1, 1, 0, 0);
        reached(planner(world, new Node(0, 1, 0), new Node(10, 1, 0), 196, Set.of()), 40);
    }

    @Test
    void aTowerGoesUpInItsOwnColumn() {
        // No edit steps up onto a block placed beside the body in mid-air: nothing is there to place it against.
        // Estimated as one, the tower goes up a column short and pays a bridge to its goal (run 20261201T054338963199Z).
        var world = new TestWorld(-12, 12, -2, 12, -6, 6).fill("minecraft:stone", -12, 12, -2, 0, -6, 6);
        assertEquals(5, scaffolded(world, new Node(4, 6, 0)));
    }

    @Test
    void aClimbBesideALedgeNeedsNoBridgeToIt() {
        var world = new TestWorld(-12, 12, -2, 12, -6, 6).fill("minecraft:stone", -12, 12, -2, 0, -6, 6)
                .fill("minecraft:bedrock", 2, 4, 1, 5, -1, 1);
        assertEquals(4, scaffolded(world, new Node(3, 6, 0)));
    }

    @Test
    void aStepUpBesideAWallNeedsOneBlockWhateverIsBelow() {
        // planEdit stops at the first block with something to place it against; the hole below it is not filled.
        var world = new TestWorld(-6, 6, -6, 8, -6, 6).fill("minecraft:bedrock", -6, 6, -6, 0, -6, 6)
                .clear(1, 1, -1, 0, 0, 0).fill("minecraft:bedrock", 1, 1, 1, 1, 1, 1);
        var goal = new Node(1, 2, 0);
        var planner = planner(world, new Node(0, 1, 0), goal, 16, Set.of());
        var r = reached(planner(world, new Node(0, 1, 0), goal, 16, Set.of())
                .withPolicy(true, true, true, true, true, 1e-6), 1000);
        assertEquals(1, r.steps().stream().mapToInt(e -> e.places().size()).sum());
        assertTrue(planner.estimate(new Node(0, 1, 0)) <= r.cost() + 1e-9,
                () -> planner.estimate(new Node(0, 1, 0)) + " against " + r.cost());
    }

    @Test
    void aStepUpBeyondAGapStandsOnAFloorThatIsPaidFor() {
        // Across one cell of nothing and one up: the search jumps gaps level only, so it bridges the cell and steps up.
        var world = new TestWorld(-6, 8, -8, 8, -6, 6).fill("minecraft:bedrock", -6, 0, -8, 0, -6, 6)
                .fill("minecraft:bedrock", 2, 8, -8, 1, -6, 6);
        bounded(world, new Node(2, 2, 0), 235);
    }

    @Test
    void aFloorPutInAGapIsWalkedOff() {
        // Three cells across, the last one level: one floor in the middle, with a step of air on each side of it, is
        // more than the search can do, but the estimate may not ask for more floors than the search lays.
        var world = new TestWorld(-6, 10, -8, 8, -6, 6).fill("minecraft:bedrock", -6, 0, -8, 0, -6, 6)
                .fill("minecraft:bedrock", 5, 10, -8, 0, -6, 6);
        bounded(world, new Node(6, 1, 0), 0);
    }

    @Test
    void aBodyInAPlacedScaffoldingStandsThere() {
        // Down inside the last scaffolding to its foot, then up a step of the far ledge.
        var world = new TestWorld(-6, 8, -8, 8, -6, 6).fill("minecraft:bedrock", -6, 0, -8, 0, -6, 6)
                .fill("minecraft:bedrock", 3, 8, -8, -2, -6, 6);
        bounded(world, new Node(4, -1, 0), 0, 16);
    }

    @Test
    void aHillAboveTheStartAndTheGoalIsWalkedOver() {
        // A ridge right across, its top 12 over both: stairs of rock lead up one side and down the other. The field's
        // box ends 8 above, and with the ridge cut off there the only way left to it is a tunnel through.
        var world = new TestWorld(-4, 40, -2, 24, -30, 30).fill("minecraft:stone", -4, 40, -2, 0, -30, 30);
        for (int i = 1; i <= 12; i++) world.fill("minecraft:stone", 3 + i, 33 - i, i, i, -30, 30);
        bounded(world, new Node(36, 1, 0), 0);
    }

    @Test
    void aFallDeeperThanTheSearchTakesIsNotOne() {
        var start = new Node(0, 1, 0);
        for (int deep : new int[]{RoutePlanner.LANDING_MAX, RoutePlanner.LANDING_MAX + 1}) {
            var world = new TestWorld(-8, 8, -30, 8, -8, 8).fill("minecraft:stone", -8, 8, -30, -deep, -8, 8)
                    .fill("minecraft:stone", -8, 0, -30, 0, -8, 8);
            double estimate = planner(world, start, new Node(4, 1 - deep, 0), 0, Set.of()).digEstimate(start);
            assertTrue(deep > RoutePlanner.LANDING_MAX == estimate > 100, deep + " down: " + estimate);
        }
    }

    private static void bounded(TestWorld world, Node goal, double least) { bounded(world, goal, least, 0); }

    /** The dig field at the start is at least this, and no more than the cheapest route costs. */
    private static void bounded(TestWorld world, Node goal, double least, int scaffolding) {
        var start = new Node(0, 1, 0);
        double estimate = planner(world, start, goal, 16, scaffolding, Set.of()).digEstimate(start);
        var r = reached(planner(world, start, goal, 16, scaffolding, Set.of())
                .withPolicy(true, true, true, true, true, 1e-6), 10_000);
        assertTrue(estimate >= least && estimate <= r.cost() + 1e-9, () -> estimate + " against " + r.cost());
    }

    private static int scaffolded(TestWorld world, Node goal) {
        return reached(planner(world, new Node(0, 1, 0), goal, 16, 16, Set.of()), 30).steps().stream()
                .mapToInt(e -> e.places().size()).sum();
    }
}
