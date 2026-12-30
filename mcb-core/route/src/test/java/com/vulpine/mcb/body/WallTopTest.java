package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The top of a fence or a wall: a block and a half over the ground nobody gets up on it, from a block beside it a player steps over. */
class WallTopTest {
    private static final String STONE = "minecraft:stone";

    /** Ground at height 1, and a wall in a lane one block wide: the only way along it is over the wall. */
    private static TestWorld lane() {
        return new TestWorld(0, 4, 0, 7, 0, 0).fill(STONE, 0, 4, 0, 0, 0, 0).wall(2, 1, 0);
    }

    private static RoutePlanner.Result plan(TestWorld world, RoutePlanner.Node from, RoutePlanner.Node to) {
        return new RoutePlanner(world, from, to, 0, RoutePlanner.LANDING_MAX, true).withFalls(FallDamage.Body.HEALTHY, false).search(5_000);
    }

    @Test
    void aWallIsNotSteppedOntoFromTheGround() {
        assertNotEquals("reached", plan(lane(), new RoutePlanner.Node(0, 1, 0), new RoutePlanner.Node(4, 1, 0)).status());
    }

    @Test
    void fromABlockBesideItABodyStepsOverTheWall() {
        var world = lane().fill(STONE, 1, 1, 1, 1, 0, 0);
        var got = plan(world, new RoutePlanner.Node(1, 2, 0), new RoutePlanner.Node(4, 1, 0));
        assertEquals("reached", got.status());
        assertTrue(got.route().contains(new RoutePlanner.Node(2, 2.5, 0)), "over the wall: " + got.route());
    }

    @Test
    void aBodyThatStandsOnAWallGetsOffIt() {
        assertEquals("reached", plan(lane(), new RoutePlanner.Node(2, 2.5, 0), new RoutePlanner.Node(4, 1, 0)).status());
    }

    /** Live, December 30: a bot filled the wall of a tower round itself and had the garden wall in front of it as its only way out. */
    @Test
    void aBodyInANicheBehindAWallIsNotBoxedIn() {
        var world = new TestWorld(0, 4, 0, 7, -1, 1).fill(STONE, 0, 4, 0, 0, -1, 1).fill(STONE, 0, 1, 1, 7, -1, 1)
            .clear(1, 1, 2, 4, 0, 0).wall(2, 1, 0);
        assertEquals("reached", plan(world, new RoutePlanner.Node(1, 2, 0), new RoutePlanner.Node(4, 1, 0)).status());
    }
}
