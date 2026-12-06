package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * An edge that failed on an earlier walk is dearer, not banned: the planner goes round it when there is another way
 * that costs less than the price, and takes it when it is the only way (a player tries the bad vine again only when
 * nothing else gets them up).
 */
class RememberedEdgeTest {
    private static final String STONE = "minecraft:stone";
    private static final Node START = new Node(0, 1, 0), GOAL = new Node(6, 1, 0);
    private static final Node A = new Node(2, 1, 0), B = new Node(3, 1, 0);
    private static final double PRICE = 40;

    /** Ground stone up to y 0 over z from -w to w: standing height 1. */
    private static TestWorld field(int w) {
        return new TestWorld(-1, 8, -3, 4, -w, w).fill(STONE, -1, 8, -3, 0, -w, w);
    }

    private static RoutePlanner planner(TestWorld world) {
        return new RoutePlanner(world, START, GOAL, 0, 3, true).withPolicy(true, true, true, true, true, 1);
    }

    private static boolean uses(List<Node> route, Node from, Node to) {
        for (int i = 0; i + 1 < route.size(); i++) if (route.get(i).equals(from) && route.get(i + 1).equals(to)) return true;
        return false;
    }

    @Test
    void aRememberedEdgeIsWalkedRoundWhenAnotherWayCostsLess() {
        var plain = planner(field(2)).search(4000);
        assertTrue(uses(plain.route(), A, B), "without memory the straight line takes the edge: " + plain.route());
        var remembered = planner(field(2)).withEdgeCosts(Map.of(List.of(A, B), PRICE)).search(4000);
        assertEquals("reached", remembered.status());
        assertFalse(uses(remembered.route(), A, B), remembered.route().toString());
        assertTrue(remembered.cost() < plain.cost() + PRICE, "the detour costs less than the price");
    }

    @Test
    void aRememberedEdgeIsStillTakenWhenItIsTheOnlyWay() {
        var plain = planner(field(0)).search(4000);
        var remembered = planner(field(0)).withEdgeCosts(Map.of(List.of(A, B), PRICE)).search(4000);
        assertEquals("reached", remembered.status(), "a cost, not a ban");
        assertTrue(uses(remembered.route(), A, B));
        assertEquals(plain.cost() + PRICE, remembered.cost(), 1e-6);
    }

    @Test
    void theOtherWayAlongTheEdgeIsNotRemembered() {
        var remembered = planner(field(0)).withEdgeCosts(Map.of(List.of(B, A), PRICE)).search(4000);
        assertEquals(planner(field(0)).search(4000).cost(), remembered.cost(), 1e-6);
    }

    @Test
    void aPriceMustBeAFiniteNumberOfTicksAtLeastZero() {
        for (double bad : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> planner(field(0)).withEdgeCosts(Map.of(List.of(A, B), bad)));
        }
    }
}
