package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

/** From the top of one lightning rod to the next beside it there is a gap a little wider than a body, and it falls in. */
class ThinTopTest {
    private static final double TOP = 1.625;

    /** A shelf at height 1 in a lane one block wide, with rods lying across it at each of these places. */
    private static TestWorld lane(int... rods) {
        var world = new TestWorld(0, 5, 0, 7, 0, 0).fill("minecraft:stone", 0, 5, 0, 0, 0, 0);
        for (int x : rods) world.rod(x, 1, 0);
        return world;
    }

    private static String plan(TestWorld world, RoutePlanner.Node from, RoutePlanner.Node to) {
        return new RoutePlanner(world, from, to, 0, RoutePlanner.LANDING_MAX, true).withFalls(FallDamage.Body.HEALTHY, false).search(5_000).status();
    }

    @Test
    void aBodyDoesNotWalkFromOneRodToTheNext() {
        assertNotEquals("reached", plan(lane(2, 3), new RoutePlanner.Node(2, TOP, 0), new RoutePlanner.Node(3, TOP, 0)));
    }

    @Test
    void oneRodAloneIsSteppedOver() {
        assertEquals("reached", plan(lane(2), new RoutePlanner.Node(0, 1, 0), new RoutePlanner.Node(5, 1, 0)));
    }

    @Test
    void aBodyBesideARodInItsCellHopsOntoIt() {
        assertEquals("reached", plan(lane(2, 3), new RoutePlanner.Node(2, 1, 0), new RoutePlanner.Node(0, 1, 0)));
    }
}
