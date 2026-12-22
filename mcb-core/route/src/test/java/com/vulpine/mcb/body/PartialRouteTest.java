package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What a search that ran out of nodes still knows: the way to the node nearest the goal by its own estimate. */
class PartialRouteTest {
    private static final String STONE = "minecraft:stone", BEDROCK = "minecraft:bedrock";

    private static RoutePlanner planner(TestWorld world, Node start, Node goal) {
        var dig = new RoutePlanner.EditPolicy(true, Map.of(STONE, 150.0), Map.of(), false, false, false, 3, 300, 300, 0,
                Set.of(), Set.of(), "minecraft:cobblestone");
        return new RoutePlanner(world, start, goal, 0, RoutePlanner.LANDING_MAX, true)
                .withMoves(true, true).withClimb(true).withGaps(2).withPolicy(true, true, true, true, true, 4).withEdits(dig);
    }

    private static TestWorld rock() {
        return new TestWorld(-4, 60, -2, 20, -8, 8).fill(STONE, -4, 60, -2, 20, -8, 8).clear(0, 0, 1, 2, 0, 0);
    }

    @Test
    void aSearchCutShortKnowsTheWayToTheNearestNodeItFound() {
        Node start = new Node(0, 1, 0), goal = new Node(50, 1, 0);
        var p = planner(rock(), start, goal);
        assertEquals("incomplete", p.search(20).status());
        var partial = p.partial();
        assertEquals(start, partial.result().route().getFirst());
        Node end = partial.result().route().getLast();
        assertTrue(end.x() > 5, "well on the way: " + end);
        assertTrue(partial.left() < partial.from(), partial.left() + " of " + partial.from());
        assertTrue(partial.result().steps().size() >= end.x() - 1, "with the cuts to get there");
    }

    @Test
    void theEstimateIsOfThePlaceNotOfTheRouteToIt() {
        Node start = new Node(0, 1, 0), goal = new Node(50, 1, 0);
        var first = planner(rock(), start, goal);
        first.search(20);
        Node end = first.partial().result().route().getLast();
        var next = planner(rock(), end, goal);
        next.search(1);
        // Searched on from there, the place is about as far as the first search said: no edit chain of the way in it.
        assertEquals(first.partial().left(), next.partial().from(), 300);
        assertTrue(next.partial().from() < first.partial().from() - 500);
    }

    @Test
    void whereTheTerrainIsTooMuchToPriceTheEstimateIsTheLinesAlone() {
        // More rock between the two pockets than the field's budget prices: beyond it every cell has one value.
        var world = new TestWorld(-40, 260, -40, 80, -40, 40).fill(STONE, -40, 260, -40, 80, -40, 40).clear(0, 0, 1, 2, 0, 0);
        var far = planner(world, new Node(0, 1, 0), new Node(200, 40, 0));
        assertEquals("incomplete", far.search(200).status());
        assertTrue(far.partial().byLine());
        assertTrue(far.partial().left() < far.partial().from() - RoutePlanner.PARTIAL_GAIN, far.partial().toString());
        var near = planner(rock(), new Node(0, 1, 0), new Node(50, 1, 0));
        near.search(20);
        assertFalse(near.partial().byLine());
    }

    @Test
    void anExhaustedSearchHasNoPartial() {
        var world = rock().fill(BEDROCK, -1, 1, 0, 3, -1, 1).clear(0, 0, 1, 2, 0, 0);
        var p = planner(world, new Node(0, 1, 0), new Node(50, 1, 0));
        assertEquals("unreachable", p.search(10_000).status());
        assertNull(p.partial());
    }

    @Test
    void aStartWithNothingToStandOnIsStrandedAndAGoalWithNoStanceIsNot() {
        // Air all through: the body's own cell has no floor and nothing is expanded.
        var air = new TestWorld(-4, 20, 0, 8, -4, 4);
        var stranded = planner(air, new Node(0, 1, 0), new Node(5, 1, 0));
        assertEquals("unreachable", stranded.search(10_000).status());
        assertEquals(0, stranded.expanded());
        assertTrue(stranded.startStranded());
        // Footing under the start, and none under the goal: also dead at zero expansions, but the start is fine.
        var floor = new TestWorld(-4, 20, 0, 8, -4, 4).fill(STONE, -4, 20, 0, 0, -4, 4);
        var goalless = planner(floor, new Node(0, 1, 0), new Node(30, 1, 0));
        assertEquals("unreachable", goalless.search(10_000).status());
        assertFalse(goalless.startStranded());
    }

    @Test
    void theProofThatAGoalCannotBeReachedIsSlicedByTheDeadlineAndFinishesWhereItStopped() {
        // A plateau at the goal with a gap no jump crosses between it and the start's platform; nothing may be edited.
        var island = new TestWorld(-4, 60, -2, 30, -20, 20).fill(STONE, -4, 2, 0, 0, -4, 4).fill(STONE, 20, 50, 0, 0, -15, 15);
        var p = new RoutePlanner(island, new Node(0, 1, 0), new Node(35, 1, 0), 0, RoutePlanner.LANDING_MAX, true)
                .withMoves(true, true).withClimb(true).withGaps(2);
        long expired = System.nanoTime() - 1;
        int slices = 0;
        RoutePlanner.Result r;
        while ("searching".equals((r = p.advance(10_000, expired)).status())) {
            assertEquals(0, p.expanded(), "no node is searched while the flood is still deciding");
            assertTrue(++slices < 10_000, "each slice makes progress");
        }
        assertTrue(slices > 1, "a wide flood takes more than one slice: " + slices);
        assertEquals("unreachable", r.status());
        assertEquals(0, p.expanded());
    }

    @Test
    void theDigEstimateIsSlicedByTheDeadlineAndChangesNothingAboutTheSearch() {
        Node start = new Node(0, 1, 0), goal = new Node(50, 1, 0);
        slicedAsWhole(() -> planner(rock(), start, goal), 20);
        slicedAsWhole(() -> planner(rock(), start, goal), 10_000);
        // The start alone spends the field's whole budget here (whereTheTerrainIsTooMuchToPriceTheEstimateIsTheLinesAlone).
        var world = new TestWorld(-40, 260, -40, 80, -40, 40).fill(STONE, -40, 260, -40, 80, -40, 40).clear(0, 0, 1, 2, 0, 0);
        slicedAsWhole(() -> planner(world, start, new Node(200, 40, 0)), 200);
    }

    @Test
    void theRiseEstimateIsSlicedByTheDeadlineAndChangesNothingAboutTheSearch() {
        // A tower to raise over open ground: only placed blocks lead up, so the rise field prices it.
        var plain = new TestWorld(-60, 60, -2, 40, -60, 60).fill(STONE, -60, 60, -2, 0, -60, 60);
        var place = new RoutePlanner.EditPolicy(true, Map.of(), Map.of(), true, true, true, 3, 300, 300, 196,
                Set.of(), Set.of(), "minecraft:cobblestone");
        slicedAsWhole(() -> new RoutePlanner(plain, new Node(0, 1, 0), new Node(30, 20, 0), 0, RoutePlanner.LANDING_MAX, true)
                .withMoves(true, true).withClimb(true).withGaps(2).withPolicy(true, true, true, true, true, 4).withEdits(place), 2_000);
    }

    @Test
    void anExitIntoUnknownSpaceUnderRockIsSlicedTheSameWay() {
        // The known world ends short of the goal, under rock: the ways on are priced by the dig field too.
        var world = new TestWorld(-4, 30, -2, 20, -8, 8).fill(STONE, -4, 30, -2, 20, -8, 8).clear(0, 0, 1, 2, 0, 0);
        slicedAsWhole(() -> {
            var dig = new RoutePlanner.EditPolicy(true, Map.of(STONE, 150.0), Map.of(), false, false, false, 3, 300, 300, 0,
                    Set.of(), Set.of(), "minecraft:cobblestone");
            return new RoutePlanner(world, new Node(0, 1, 0), new Node(60, 1, 0), 0, RoutePlanner.LANDING_MAX, true, 2)
                    .withMoves(true, true).withClimb(true).withGaps(2).withPolicy(true, true, true, true, true, 4).withEdits(dig);
        }, 2_000);
    }

    @Test
    void aRoomTheFieldCannotEnterIsPricedInAFewSlices() {
        // Bedrock all round the start: the field settles all it can outside and never comes in, so each cell of the
        // room is priced from its nearest settled one. That look must not start from nothing for every cell.
        var world = new TestWorld(-12, 40, -4, 30, -14, 14).fill(STONE, -12, 40, -4, 30, -14, 14)
                .fill(BEDROCK, -10, 19, 0, 22, -10, 10).clear(-9, 18, 1, 21, -9, 9);
        int slices = slicedAsWhole(() -> planner(world, new Node(0, 1, 0), new Node(30, 1, 0)), 10_000);
        assertTrue(slices < 60, "slices: " + slices);
    }

    @Test
    void theNearestSettledCellIsTheCheapestOfTheFirstCubeAroundThatHasOne() {
        var world = new TestWorld(-12, 40, -4, 30, -14, 14).fill(STONE, -12, 40, -4, 30, -14, 14)
                .fill(BEDROCK, -10, 19, 0, 22, -10, 10).clear(-9, 18, 1, 21, -9, 9);
        var p = planner(world, new Node(0, 1, 0), new Node(30, 1, 0));
        p.search(10_000);
        int none = 0, far = 0;
        for (int x = -10; x <= 19; x += 2) for (int y = 0; y <= 9; y++) for (int z = -10; z <= 10; z += 2) {
            if (!Double.isNaN(p.settledAt(x, y, z))) continue;
            int[] expected = nearestByLooking(p, x, y, z);
            assertArrayEquals(expected, p.nearestSettled(x, y, z), "from " + x + " " + y + " " + z);
            if (expected == null) none++;
            else if (Math.abs(expected[0] - x) > 4 || Math.abs(expected[1] - y) > 4) far++;
        }
        assertTrue(far > 50, "cells well inside: " + far + ", without any: " + none);
    }

    private static int[] nearestByLooking(RoutePlanner p, int x, int y, int z) {
        for (int r = 1; r <= 16; r++) {
            int[] best = null;
            double least = Double.POSITIVE_INFINITY;
            for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) != r) continue;
                double d = p.settledAt(x + dx, y + dy, z + dz);
                if (Double.isNaN(d) || d >= least) continue;
                least = d;
                best = new int[]{x + dx, y + dy, z + dz};
            }
            if (best != null) return best;
        }
        return null;
    }

    /** The search in slices that are all past their deadline, each held to one stride, ends as the search in one go does. */
    private static int slicedAsWhole(java.util.function.Supplier<RoutePlanner> make, int nodes) {
        var whole = make.get();
        var expected = whole.search(nodes);
        assertTrue(whole.pricedCells() > RoutePlanner.FIELD_STRIDE, "enough to price to need slices: " + whole.pricedCells());
        var p = make.get();
        long expired = System.nanoTime() - 1;
        int slices = 0, before = 0;
        RoutePlanner.Result r;
        do {
            r = p.advance(nodes, expired);
            int settled = p.pricedCells() - before;
            assertTrue(settled <= RoutePlanner.FIELD_STRIDE, "slice " + slices + " settled " + settled);
            before = p.pricedCells();
            assertTrue(++slices < 10_000, "each slice makes progress");
        } while (r.status().equals("searching"));
        assertTrue(slices > 1, "more than one slice");
        assertEquals(expected.status(), r.status());
        assertEquals(expected.route(), r.route());
        assertEquals(expected.expanded(), r.expanded());
        assertEquals(expected.cost(), r.cost(), 0);
        assertEquals(expected.steps().size(), r.steps().size());
        assertEquals(whole.pricedCells(), p.pricedCells());
        if (whole.partial() == null) {
            assertNull(p.partial());
            return slices;
        }
        assertEquals(whole.partial().from(), p.partial().from(), 0);
        assertEquals(whole.partial().left(), p.partial().left(), 0);
        assertEquals(whole.partial().result().route(), p.partial().result().route());
        return slices;
    }

    @Test
    void aSearchThatRanOutOfPlacesNearItsStartWasEnclosedThere() {
        var box = rock().fill(BEDROCK, -1, 1, 0, 3, -1, 1).clear(0, 0, 1, 2, 0, 0);
        var p = planner(box, new Node(0, 1, 0), new Node(50, 1, 0));
        assertFalse(p.enclosed(), "not searched yet");
        assertEquals("unreachable", p.search(10_000).status());
        assertTrue(p.enclosed(9));
        assertTrue(p.enclosed());

        // Reachable cells up to exact ENCLOSED_BLOCKS (9) stay enclosed; one cell past (10) does not.
        int r = RoutePlanner.ENCLOSED_BLOCKS;
        var atRadius = rock().fill(BEDROCK, -2, r + 2, -1, 4, -2, 2).clear(0, r, 1, 2, 0, 0);
        var pAtRadius = planner(atRadius, new Node(0, 1, 0), new Node(50, 1, 0));
        assertEquals("unreachable", pAtRadius.search(10_000).status());
        assertTrue(pAtRadius.enclosed());

        var pastRadius = rock().fill(BEDROCK, -2, r + 3, -1, 4, -2, 2).clear(0, r + 1, 1, 2, 0, 0);
        var pPastRadius = planner(pastRadius, new Node(0, 1, 0), new Node(50, 1, 0));
        assertEquals("unreachable", pPastRadius.search(10_000).status());
        assertFalse(pPastRadius.enclosed());
    }

    @Test
    void aSearchThatGotFarFromItsStartOrReachedItsGoalWasNotEnclosed() {
        // a long passage through bedrock, the goal in a room of its own beyond its end
        var passage = rock().fill(BEDROCK, -4, 20, -2, 20, -8, 8).clear(0, 15, 1, 2, 0, 0).clear(18, 18, 1, 2, 0, 0);
        var far = planner(passage, new Node(0, 1, 0), new Node(18, 1, 0));
        assertEquals("unreachable", far.search(10_000).status());
        assertFalse(far.enclosed(9), "the passage leads further than that");
        assertTrue(far.enclosed(15));
        var there = planner(rock(), new Node(0, 1, 0), new Node(4, 1, 0));
        assertEquals("reached", there.search(10_000).status());
        assertFalse(there.enclosed(9));
    }

    @Test
    void aReachedGoalHasNoPartialAndNeitherHasASearchStillRunning() {
        var p = planner(rock(), new Node(0, 1, 0), new Node(4, 1, 0));
        assertNull(p.partial());
        assertEquals("reached", p.search(10_000).status());
        assertNull(p.partial());
    }

    @Test
    void aSetOfGoalsIsMeasuredToTheNearest() {
        Node start = new Node(0, 1, 0);
        var one = planner(rock(), start, start).withGoals(Map.of(new Node(30, 1, 0), 0.0));
        var two = planner(rock(), start, start).withGoals(Map.of(new Node(30, 1, 0), 0.0, new Node(50, 1, 4), 0.0));
        assertEquals("incomplete", one.search(20).status());
        assertEquals("incomplete", two.search(20).status());
        assertEquals(one.partial().from(), two.partial().from(), 1e-9);
        assertEquals(one.partial().result().route(), two.partial().result().route());
    }
}
