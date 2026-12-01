package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** One search over many goal cells, each with the extra ticks ending there costs. */
class GoalSetTest {
    private static final String STONE = "minecraft:stone";
    private static final Node START = new Node(0, 1, 0);

    private static TestWorld ground() {
        return new TestWorld(-24, 24, -3, 12, -24, 24).fill(STONE, -24, 24, -3, 0, -24, 24);
    }

    private static RoutePlanner.EditPolicy digging(int supply, Set<Long> keep) {
        return new RoutePlanner.EditPolicy(true, Map.of(STONE, 20.0), Map.of(), supply > 0, supply > 0, supply > 0, 3, 64,
                64, supply, keep, Set.of(), "minecraft:cobblestone");
    }

    private static RoutePlanner planner(TestWorld world, Node goal, RoutePlanner.EditPolicy edits) {
        return planner(world, goal, edits, 0);
    }

    private static RoutePlanner planner(TestWorld world, Node goal, RoutePlanner.EditPolicy edits, double unknown) {
        var p = new RoutePlanner(world, START, goal, 0, RoutePlanner.LANDING_MAX, true, unknown)
                .withMoves(true, true).withClimb(true).withGaps(2)
                .withPolicy(true, true, true, true, true, edits == null ? 1 : 4);
        return edits == null ? p : p.withEdits(edits);
    }

    private static RoutePlanner.Result search(TestWorld world, RoutePlanner.EditPolicy edits, Map<Node, Double> ends) {
        return planner(world, START, edits).withGoals(ends).search(10_000);
    }

    private static Node end(RoutePlanner.Result r) {
        assertEquals("reached", r.status(), () -> "expanded " + r.expanded());
        return r.route().getLast();
    }

    private static Map<Node, Double> free(Node... ends) {
        var out = new HashMap<Node, Double>();
        for (var e : ends) out.put(e, 0.0);
        return out;
    }

    private static void same(String what, TestWorld world, Node goal, RoutePlanner.EditPolicy edits) {
        for (double unknown : new double[]{0, 2}) {
            var one = planner(world, goal, edits, unknown).search(10_000);
            var set = planner(world, goal, edits, unknown).withGoals(Map.of(goal, 0.0)).search(10_000);
            assertEquals(one.status(), set.status(), what);
            assertEquals(one.route(), set.route(), what);
            assertEquals(one.expanded(), set.expanded(), what);
            assertEquals(one.cost(), set.cost(), what);
            assertEquals(steps(one), steps(set), what);
        }
    }

    private static List<String> steps(RoutePlanner.Result r) {
        return r.steps().stream().map(s -> s.kind() + s.source() + s.target()
                + s.breaks().stream().map(Arrays::toString).toList() + s.places().stream().map(Arrays::toString).toList()).toList();
    }

    @Test
    void aSetOfOneIsTheSingleGoal() {
        var dig = digging(0, Set.of());
        var place = digging(64, Set.of());
        for (var edits : new RoutePlanner.EditPolicy[]{null, dig, place}) {
            same("flat", ground(), new Node(15, 1, 4), edits);
            same("walled", ground().fill(STONE, 8, 8, 1, 4, -20, 20), new Node(15, 1, 4), edits);
            same("pit", ground().clear(-6, -3, -2, 0, 5, 9), new Node(-4, -2, 7), edits);
            same("terrace", ground().fill(STONE, 6, 24, 1, 5, -24, 24), new Node(15, 6, 4), edits);
            same("in the rock", ground().fill(STONE, 6, 24, 1, 9, -24, 24), new Node(15, 4, 4), edits);
            same("in the air", ground(), new Node(9, 5, 0), edits);
            same("beyond the known", ground(), new Node(40, 1, 0), edits);
            same("where it stands", ground(), START, edits);
            same("over a lake", ground().water(5, 9, -1, 0, -24, 24), new Node(14, 1, 0), edits);
        }
    }

    @Test
    void theNearestGoalEndsTheSearch() {
        var r = search(ground(), null, free(new Node(-20, 1, 0), new Node(6, 1, 1), new Node(20, 1, 20)));
        assertEquals(new Node(6, 1, 1), end(r));
    }

    @Test
    void aGoalInsideRockLosesToOneThatIsOpenAndAlmostAsNear() {
        var world = ground().fill(STONE, 5, 12, 1, 6, -24, 24);
        var r = search(world, digging(0, Set.of()), free(new Node(8, 1, 0), new Node(-9, 1, 0)));
        assertEquals(new Node(-9, 1, 0), end(r));
        assertTrue(r.steps().isEmpty());
        assertTrue(r.expanded() < 100, () -> "expanded " + r.expanded());
    }

    @Test
    void manyGoalsNobodyCanReachDoNotHideTheOneThatIs() {
        // Twenty-nine pockets sealed in rock the rules keep, all nearer than the open goal.
        var world = ground();
        var keep = new HashSet<Long>();
        Map<Node, Double> ends = new HashMap<>();
        for (int i = 0; i < 29; i++) {
            int x = 3 + 3 * (i % 5), z = -9 + 3 * (i / 5);
            for (int px = x - 1; px <= x + 1; px++) for (int pz = z - 1; pz <= z + 1; pz++) for (int y = 0; y <= 4; y++) {
                boolean inside = px == x && pz == z && (y == 1 || y == 2);
                if (!inside) world.fill(STONE, px, px, y, y, pz, pz);
                keep.add(RoutePlanner.key(px, y, pz));
            }
            ends.put(new Node(x, 1, z), 0.0);
        }
        ends.put(new Node(-20, 1, 18), 0.0);
        var r = search(world, digging(0, keep), ends);
        assertEquals(new Node(-20, 1, 18), end(r));
        assertTrue(r.expanded() < 1_000, () -> "expanded " + r.expanded());
    }

    @Test
    void theExtraCostOfAnEndCountsAndBelongsToTheResult() {
        var near = new Node(5, 1, 0);
        var far = new Node(-8, 1, 0);
        assertEquals(near, end(search(ground(), null, Map.of(near, 5.0, far, 0.0))));
        assertEquals(far, end(search(ground(), null, Map.of(near, 60.0, far, 0.0))));
        var only = search(ground(), null, Map.of(near, 60.0));
        assertEquals(near, end(only), "a dear end is still an end");
        assertEquals(search(ground(), null, Map.of(near, 0.0)).cost() + 60, only.cost(), 1e-9);
    }

    @Test
    void aClaimedGoalIsPricedInTheEstimateToo() {
        var taken = new Node(6, 1, 0);
        var next = new Node(9, 1, 0);
        var prices = Map.of(RoutePlanner.key(6, 1, 0), 60.0);
        var r = planner(ground(), START, digging(0, Set.of())).withGoals(free(taken, next)).withStanceCosts(prices).search(10_000);
        assertEquals(next, end(r));
        var alone = planner(ground(), START, digging(0, Set.of())).withGoals(free(taken)).withStanceCosts(prices).search(10_000);
        assertEquals(taken, end(alone), "a price, not a wall");
    }

    @Test
    void aGoalThatCanNeverBeAStanceIsNoGoal() {
        var r = search(ground(), null, free(new Node(2, 6, 0), new Node(9, 1, 0)));
        assertEquals(new Node(9, 1, 0), end(r));
        var none = search(ground(), null, free(new Node(2, 6, 0), new Node(3, 5, 0)));
        assertEquals("unreachable", none.status());
        assertEquals(0, none.expanded());
    }

    @Test
    void goalsNoWalkCanReachAreRefusedWithoutASearch() {
        // Islands over nothing and no block to place: the backward flood from all of them closes at once.
        var world = new TestWorld(-4, 34, -3, 40, -4, 4).fill(STONE, -4, 4, 0, 0, -4, 4).fill(STONE, 20, 22, 0, 0, 0, 0)
                .fill(STONE, 27, 28, 0, 0, 0, 0);
        var r = search(world, null, free(new Node(21, 1, 0), new Node(28, 1, 0)));
        assertEquals("unreachable", r.status());
        assertEquals(0, r.expanded());
    }

    @Test
    void aStandOnASlabIsItsCell() {
        var world = ground();
        world.slab(7, 1, 0);
        assertEquals(new Node(7, 1.5, 0), end(search(world, null, free(new Node(7, 1, 0)))));
    }

    @Test
    void aBodyStandingOnOneOfThemHasArrived() {
        var r = search(ground(), null, free(new Node(9, 1, 0), START));
        assertEquals(List.of(START), r.route());
        assertEquals("reached", r.status());
    }

    @Test
    void goalsAboveAndAcrossAreClimbedToAndBridged() {
        var cliff = ground().fill(STONE, 8, 24, 1, 8, -24, 24);
        assertEquals(new Node(8, 9, 0), end(search(cliff, digging(64, Set.of()), free(new Node(8, 9, 0), new Node(8, 9, 5)))));
        var gulf = new TestWorld(-4, 30, -6, 12, -6, 6).fill(STONE, -4, 2, 0, 0, -6, 6).fill(STONE, 9, 14, 0, 0, -6, 6);
        var r = search(gulf, digging(64, Set.of()), free(new Node(12, 1, 0), new Node(13, 1, 2)));
        assertEquals(new Node(12, 1, 0), end(r));
        assertTrue(r.expanded() < 500, () -> "expanded " + r.expanded());
    }

    @Test
    void aGoalSetNeedsAGoalTheTickCostsAndPricesThatAreNotNegative() {
        assertThrows(IllegalArgumentException.class, () -> planner(ground(), START, null).withGoals(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> planner(ground(), START, null).withGoals(Map.of(START, -1.0)));
        assertThrows(IllegalStateException.class, () -> new RoutePlanner(ground(), START, START, 0, 3, true)
                .withPolicy(false, false, false, true, true, 1).withGoals(free(START)).search(10));
    }

    @Test
    void thousandsOfGoalsAreEstimatedWithoutReadingThemAll() {
        var world = ground();
        Map<Node, Double> ends = new HashMap<>();
        for (int x = 5; x <= 24; x++) for (int z = -24; z <= 24; z++) for (int y = 1; y <= 8; y++) ends.put(new Node(x, y, z), 0.0);
        var r = search(world, digging(0, Set.of()), ends);
        assertEquals(5, end(r).x());
        assertTrue(r.expanded() < 100, () -> "expanded " + r.expanded());
    }
}
