package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.EditPolicy;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.body.RoutePlanner.Result;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** When a route leaves the ground: a long gap, a wind charge up a wall, a landing on poured water; and when it does not. */
class LeapPlanningTest {
    private static final String STONE = "minecraft:stone", COBBLE = "minecraft:cobblestone";
    private static final Node START = new Node(0, 1, 0);

    /** Bedrock floor at y 0 under open air. */
    private static TestWorld field() {
        return new TestWorld(-6, 24, -3, 40, -6, 6).fill("minecraft:bedrock", -6, 24, -3, 0, -6, 6);
    }

    private static RoutePlanner on(TestWorld w, Node from, Node to, FallDamage.Body body, int charges, boolean bucket) {
        return new RoutePlanner(w, from, to, 0, RoutePlanner.LANDING_MAX, true).withMoves(true, true).withClimb(true).withGaps(3)
                .withFalls(body, false).withLeaps(charges, bucket);
    }

    private static EditPolicy blocks(int solid, int scaffolding) {
        return new EditPolicy(true, Map.of(), Map.of(), true, true, true, 3, 64, 64, solid + scaffolding, Set.of(), Set.of(), COBBLE,
                List.of(COBBLE), Map.of(), scaffolding);
    }

    private static List<Leap> leaps(Result r) {
        assertEquals("reached", r.status());
        return r.leaps().stream().map(RoutePlanner.Leaped::kind).toList();
    }

    /** A cliff of this height across the whole field, from x 5 on. */
    private static TestWorld cliff(int height) {
        return field().fill(STONE, 5, 24, 1, height, -6, 6);
    }

    @Test
    void aGapOfThreeIsJumpedAndOneOfFourIsNot() {
        var three = field().clear(5, 7, -3, 0, -6, 6);
        assertEquals(List.of(Leap.GAP), leaps(on(three, START, new Node(12, 1, 0), FallDamage.Body.HEALTHY, 0, false).search(4000)));
        var four = field().clear(5, 8, -3, 0, -6, 6);
        assertEquals("unreachable", on(four, START, new Node(13, 1, 0), FallDamage.Body.HEALTHY, 0, false).search(4000).status());
    }

    @Test
    void aWindChargeIsTheWayUpACliffWithNothingToPlace() {
        for (int height : new int[] {2, 6, 11}) {
            Node top = new Node(9, height + 1, 0);
            assertEquals(List.of(Leap.WIND), leaps(on(cliff(height), START, top, FallDamage.Body.HEALTHY, 1, false).search(4000)));
            assertEquals("unreachable", on(cliff(height), START, top, FallDamage.Body.HEALTHY, 0, false).search(4000).status());
        }
        assertEquals("unreachable", on(cliff(12), START, new Node(9, 13, 0), FallDamage.Body.HEALTHY, 5, false).search(4000).status());
    }

    @Test
    void aLaunchBeatsAHighPillarAndAPillarBeatsItForALowWall() {
        var high = on(cliff(6), START, new Node(9, 7, 0), FallDamage.Body.HEALTHY, 3, false)
                .withPolicy(true, true, true, true, true, 4).withEdits(blocks(0, 32)).search(10_000);
        assertEquals(List.of(Leap.WIND), leaps(high));
        assertTrue(high.steps().isEmpty(), "no block placed: " + high.steps());
        var low = on(cliff(2), START, new Node(9, 3, 0), FallDamage.Body.HEALTHY, 3, false)
                .withPolicy(true, true, true, true, true, 4).withEdits(blocks(0, 32)).search(10_000);
        assertEquals(List.of(), leaps(low));
        // the stairs a few steps away cost less than a charge
        var stairs = cliff(6);
        for (int i = 0; i < 6; i++) stairs.fill(STONE, i - 1, i - 1, 1, i, 5, 5);
        assertEquals(List.of(), leaps(on(stairs, START, new Node(9, 7, 0), FallDamage.Body.HEALTHY, 3, false).search(4000)));
    }

    @Test
    void aRouteThrowsNoMoreChargesThanTheBodyHolds() {
        var steps = cliff(8).fill(STONE, 12, 24, 1, 16, -6, 6);
        Node top = new Node(16, 17, 0);
        assertEquals(List.of(Leap.WIND, Leap.WIND), leaps(on(steps, START, top, FallDamage.Body.HEALTHY, 2, false).search(4000)));
        var one = on(steps, START, top, FallDamage.Body.HEALTHY, 1, false).search(4000);
        assertTrue(!one.status().equals("reached"), one.status());
    }

    @Test
    void noChargeIsThrownUnderACeilingOrBesideALever() {
        Node top = new Node(9, 7, 0);
        var roofed = cliff(6).fill(STONE, 0, 24, 8, 8, -6, 6);
        assertEquals("unreachable", on(roofed, new Node(2, 1, 0), new Node(9, 7, 0), FallDamage.Body.HEALTHY, 3, false)
                .search(4000).status());
        var ledge = cliff(6);
        RouteGeometry.Reader levers = (x, y, z) -> x == 4 && y == 1 && z % 3 == 0
                ? Map.of("block", "minecraft:lever", "fluid", "minecraft:empty", "collision_boxes", List.of()) : ledge.cell(x, y, z);
        var r = new RoutePlanner(levers, START, top, 0, RoutePlanner.LANDING_MAX, true).withMoves(true, true).withClimb(true).withGaps(3)
                .withLeaps(3, false).search(4000);
        assertTrue(!r.status().equals("reached"), r.status());
    }

    /** A tower of this height, one block wide, with the ground all round. */
    private static TestWorld tower(int height) {
        return field().fill(STONE, 0, 0, 1, height, 0, 0);
    }

    @Test
    void aFallThatHurtsIsLandedOnWaterAndASmallOneTaken() {
        Node goal = new Node(6, 1, 0);
        for (int height : new int[] {6, 12, 20}) {
            var r = on(tower(height), new Node(0, height + 1, 0), goal, FallDamage.Body.HEALTHY, 0, true).search(4000);
            assertEquals(List.of(Leap.CLUTCH), leaps(r), "from " + height);
        }
        for (int height : new int[] {3, 4}) {
            assertEquals(List.of(), leaps(on(tower(height), new Node(0, height + 1, 0), goal, FallDamage.Body.HEALTHY, 0, true).search(4000)));
        }
    }

    @Test
    void waterIsNotTrustedWhereAMissWouldKill() {
        Node top = new Node(0, 21, 0), goal = new Node(6, 1, 0);
        assertEquals("reached", on(tower(20), top, goal, FallDamage.Body.HEALTHY.withHealth(18), 0, true).search(4000).status());
        assertTrue(!on(tower(20), top, goal, FallDamage.Body.HEALTHY.withHealth(17), 0, true).search(4000).status().equals("reached"));
    }

    @Test
    void aBodyThatMayNotBeHurtStillLandsOnWater() {
        var r = new RoutePlanner(tower(10), new Node(0, 11, 0), new Node(6, 1, 0), 0, RoutePlanner.LANDING_MAX, true).withMoves(true, true)
                .withClimb(true).withGaps(3).withFalls(FallDamage.Body.HEALTHY, true).withLeaps(0, true).search(4000);
        assertEquals(List.of(Leap.CLUTCH), leaps(r));
    }

    @Test
    void waterGoesDownStraightAwayWhereScaffoldingWouldHaveToBeBuilt() {
        var r = on(tower(16), new Node(0, 17, 0), new Node(6, 1, 0), FallDamage.Body.HEALTHY, 0, true)
                .withPolicy(true, true, true, true, true, 4).withEdits(blocks(16, 64)).search(10_000);
        assertEquals(List.of(Leap.CLUTCH), leaps(r));
        assertTrue(r.steps().isEmpty(), String.valueOf(r.steps()));
    }
}
