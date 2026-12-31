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

    /** Two bots stood on the end of a ladder still being built and were held to be nowhere (live tower, December 30). */
    @Test
    void aBodyOnTheEndOfALadderGetsDownItOrOffToTheSide() {
        var world = new TestWorld(0, 6, 0, 10, 0, 2).fill("minecraft:stone", 0, 6, 0, 0, 0, 2).ladder(2, 1, 4, 1);
        assertEquals("reached", plan(world, new RoutePlanner.Node(2, 5, 1), new RoutePlanner.Node(5, 1, 1)), "down");
        world.fill("minecraft:stone", 3, 6, 4, 4, 0, 2);
        assertEquals("reached", plan(world, new RoutePlanner.Node(2, 5, 1), new RoutePlanner.Node(5, 5, 1)), "to the side");
    }

    /** All four corners of a body on a pane hang over nothing; it was held to be nowhere, and no step off it was allowed. */
    @Test
    void aBodyOffTheMiddleOfAPaneMayStepBackAndAway() {
        var world = new TestWorld(0, 5, 0, 12, 0, 2).fill("minecraft:stone", 0, 5, 0, 0, 0, 2).fill("minecraft:stone", 3, 3, 1, 5, 1, 1);
        for (int y = 1; y <= 5; y++) world.pane(2, y, 1);
        var geometry = new RouteGeometry(world);
        var pose = new RouteMotor.Pose(2.18, 6, 1.4, 0, 0, 0, true, 20, false);
        assertEquals(true, geometry.safe(turned(pose, 2.5, 1.5), new RouteMotor.Point(2, 6, 1), 6, .33, false, 3), "back to the middle");
        assertEquals(true, geometry.safe(turned(pose, 3.5, 1.5), new RouteMotor.Point(3, 6, 1), 6, .3, false, 3), "on to the ledge");
        assertEquals(false, geometry.safe(turned(pose, 1.5, 1.5), new RouteMotor.Point(1, 6, 1), 6, .6, false, 3), "not off the other side");
    }

    /**
     * Between two flights of stairs a pane stands on each step. The bots ran down those panes and slid off them, to the
     * bottom of the tower (live tower, December 31).
     */
    @Test
    void aBodyDoesNotWalkOverPanesBesideADeepHole() {
        var world = new TestWorld(0, 6, 0, 20, 0, 2).fill("minecraft:stone", 0, 1, 13, 13, 0, 2).fill("minecraft:stone", 5, 6, 9, 9, 0, 2);
        for (int x = 2; x <= 4; x++) world.pane(x, 14 - x, 1);
        assertNotEquals("reached", plan(world, new RoutePlanner.Node(0, 14, 1), new RoutePlanner.Node(6, 10, 1)), "over the drop");
        assertEquals(true, new RouteGeometry(world).slippery(3, 12, 1));
        world.fill("minecraft:stone", 0, 6, 9, 9, 0, 2);
        assertEquals(false, new RouteGeometry(world).slippery(3, 12, 1), "a floor two blocks down does no harm");
        assertEquals("reached", plan(world, new RoutePlanner.Node(0, 14, 1), new RoutePlanner.Node(6, 10, 1)), "and then the panes will do");
    }

    @Test
    void aBodyThatStandsOnAPaneBesideADeepHoleGetsOffIt() {
        var world = new TestWorld(0, 6, 0, 12, 0, 2).fill("minecraft:stone", 0, 2, 7, 7, 0, 2).pane(3, 7, 1).pane(4, 7, 1);
        assertEquals("reached", plan(world, new RoutePlanner.Node(3, 8, 1), new RoutePlanner.Node(0, 8, 1)));
    }

    /** Its rim is a block up and its floor lower: a jump clears it. A bot between two hoppers was held to be boxed in (the dome in the simulator, December 31). */
    @Test
    void aBodyHopsIntoAHopperAndOutOfIt() {
        var world = new TestWorld(0, 5, 0, 5, 0, 0).fill("minecraft:stone", 0, 5, 0, 0, 0, 0).hopper(2, 1, 0);
        assertEquals("reached", plan(world, new RoutePlanner.Node(1, 1, 0), new RoutePlanner.Node(2, 1.6875, 0)), "in");
        assertEquals("reached", plan(world, new RoutePlanner.Node(2, 1.6875, 0), new RoutePlanner.Node(4, 1, 0)), "out");
        assertEquals("reached", plan(world, new RoutePlanner.Node(0, 1, 0), new RoutePlanner.Node(5, 1, 0)), "over");
        world.hopper(3, 1, 0).hopper(3, 2, 0).fill("minecraft:stone", 4, 5, 1, 2, 0, 0);
        assertNotEquals("reached", plan(world, new RoutePlanner.Node(0, 1, 0), new RoutePlanner.Node(5, 3, 0)), "from the bowl the rim of the next is higher than a jump");
    }

    /**
     * A wall is half a block higher than its cell. Off the middle of one, with two corners over the floor beside it, a body was held to rest on
     * nothing: it took no step for 25 minutes, and every walk of it failed after eight ticks (live tower, December 30).
     */
    @Test
    void aBodyOffTheMiddleOfAWallMayStepBack() {
        var world = new TestWorld(0, 4, 0, 10, 0, 4).fill("minecraft:stone", 0, 4, 3, 3, 3, 4).wall(2, 3, 2);
        var geometry = new RouteGeometry(world);
        var pose = new RouteMotor.Pose(2.36, 4.5, 2.8, 0, 0, 0, true, 20, false);
        assertEquals(true, geometry.safe(turned(pose, 2.5, 2.5), new RouteMotor.Point(2, 4.5, 2), 4.5, .33, false, 3), "back to the middle");
    }

    /** The way down from a parapet leads over the wall beside it: planned 26 times a walk, and refused at each first step (the same evening). */
    @Test
    void aBodyStepsDownFromAParapetOntoAWallAndOffIt() {
        var world = new TestWorld(0, 4, 0, 10, 0, 4).fill("minecraft:stone", 0, 4, 2, 2, 0, 1).fill("minecraft:stone", 0, 4, 2, 4, 3, 3).wall(2, 3, 2);
        var geometry = new RouteGeometry(world);
        var up = new RouteMotor.Pose(2.5, 5, 3.26, 0, 0, 0, true, 20, false);
        assertEquals(true, geometry.safe(turned(up, 2.5, 2.5), new RouteMotor.Point(2, 4.5, 2), 5, .76, false, 3), "on to the wall");
        var on = new RouteMotor.Pose(2.5, 4.5, 2.5, 0, 0, 0, true, 20, false);
        assertEquals(true, geometry.safe(turned(on, 2.5, 1.5), new RouteMotor.Point(2, 3, 1), 4.5, 1, false, 3), "off it");
    }

    private static RouteMotor.Pose turned(RouteMotor.Pose p, double x, double z) {
        return new RouteMotor.Pose(p.x(), p.y(), p.z(), 0, 0, Math.toDegrees(Math.atan2(-(x - p.x()), z - p.z())), true, 20, false);
    }
}
