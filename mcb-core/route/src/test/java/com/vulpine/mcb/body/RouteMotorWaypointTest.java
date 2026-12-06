package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A waypoint is done when the body is grounded in its column at its stance height, wherever in the column it is:
 * on the edge it entered by or the one it leaves by, at a step's height or a block's.
 */
class RouteMotorWaypointTest {
    private static final String STONE = "minecraft:stone";
    private static final Map<String, Object> STAIR = Map.of("block", "minecraft:oak_stairs", "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0.0, 0.0, 0.0, 1.0, 0.5, 1.0), List.of(0.5, 0.5, 0.0, 1.0, 1.0, 1.0)));

    /** Stone to y 0 (stance 1) along x -4..8 in one lane. */
    private static TestWorld lane() {
        return new TestWorld(-4, 8, 0, 12, 0, 0).fill(STONE, -4, 8, 0, 0, 0, 0);
    }

    private static RouteMotor motor(RouteMotor.Point... route) {
        return new RouteMotor("wp", List.of(route), new RouteMotor.Policy(true, true, true, RoutePlanner.LANDING_MAX));
    }

    private static RouteMotor.Pose grounded(double x, double y) {
        return new RouteMotor.Pose(x, y, .5, 0, 0, -90, true, 20);
    }

    /** Starts the motor on its first point, then puts the body where the test says and ticks once. */
    private static int nextIndexAt(RouteMotor motor, RouteGeometry world, RouteMotor.Pose start, RouteMotor.Pose then) {
        motor.tick(start, world);
        motor.tick(then, world);
        return (int) motor.status().get("next_index");
    }

    @Test
    void aDescentIsDoneWhenTheBodyHasLandedOnTheFarEdgeOfItsColumn() {
        var world = new RouteGeometry(lane().fill(STONE, -4, 0, 1, 1, 0, 0));
        var motor = motor(new RouteMotor.Point(0, 2, 0), new RouteMotor.Point(1, 1, 0), new RouteMotor.Point(2, 1, 0));
        assertEquals(2, nextIndexAt(motor, world, grounded(.5, 2), grounded(1.95, 1)));
    }

    @Test
    void aDescentIsNotDoneWhileTheBodyIsStillAboveTheLanding() {
        var world = new RouteGeometry(lane().fill(STONE, -4, 0, 1, 1, 0, 0));
        var motor = motor(new RouteMotor.Point(0, 2, 0), new RouteMotor.Point(1, 1, 0), new RouteMotor.Point(2, 1, 0));
        assertEquals(1, nextIndexAt(motor, world, grounded(.5, 2), new RouteMotor.Pose(1.5, 1.6, .5, .1, 0, -90, false, 20)));
    }

    @Test
    void aSlabIsDoneTheMomentTheBodyStandsOnItsLeadingEdge() {
        var world = new RouteGeometry(lane().slab(2, 1, 0).slab(3, 1, 0));
        var motor = motor(new RouteMotor.Point(0, 1, 0), new RouteMotor.Point(1, 1, 0),
                new RouteMotor.Point(2, 1.5, 0), new RouteMotor.Point(3, 1.5, 0));
        assertEquals(3, nextIndexAt(motor, world, grounded(.5, 1), grounded(2.02, 1.5)));
    }

    @Test
    void aStairsLowerHalfIsDoneAtItsStepHeight() {
        var cells = lane();
        RouteGeometry.Reader reader = (x, y, z) -> x == 2 && y == 1 && z == 0 ? STAIR : cells.cell(x, y, z);
        var motor = motor(new RouteMotor.Point(0, 1, 0), new RouteMotor.Point(1, 1, 0),
                new RouteMotor.Point(2, 1.5, 0), new RouteMotor.Point(3, 1, 0));
        assertEquals(3, nextIndexAt(motor, new RouteGeometry(reader), grounded(.5, 1), grounded(2.1, 1.5)));
    }

    @Test
    void aSlabIsNotDoneAtTheHeightOfTheBlockUnderIt() {
        var world = new RouteGeometry(lane().slab(2, 1, 0).slab(3, 1, 0));
        var motor = motor(new RouteMotor.Point(0, 1, 0), new RouteMotor.Point(1, 1, 0),
                new RouteMotor.Point(2, 1.5, 0), new RouteMotor.Point(3, 1.5, 0));
        assertEquals(2, nextIndexAt(motor, world, grounded(.5, 1), grounded(1.5, 1)), "the level cell before the slab is done");
        motor.tick(grounded(2.5, 1), world);
        assertEquals(2, motor.status().get("next_index"), "in the slab's column but a half block too low");
    }
}
