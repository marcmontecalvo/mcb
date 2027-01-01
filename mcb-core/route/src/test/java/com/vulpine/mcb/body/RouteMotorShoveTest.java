package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Two bodies that touch shove each other. Live tower, December 30: a bot climbed up behind another one that stood on a
 * scaffold 22 blocks up, and pushed it off.
 */
class RouteMotorShoveTest {
    private static final String STONE = "minecraft:stone";

    /** A ledge one block wide, eight over the ground: a lane along x at height 9. */
    private static RouteGeometry ledge() {
        return new RouteGeometry(new TestWorld(-2, 9, 0, 14, -2, 2).fill(STONE, -2, 9, 0, 0, -2, 2).fill(STONE, -2, 9, 8, 8, 0, 0));
    }

    private static RouteGeometry ground() {
        return new RouteGeometry(new TestWorld(-2, 9, 8, 14, -2, 2).fill(STONE, -2, 9, 8, 8, -2, 2));
    }

    private static RouteMotor motor() {
        return new RouteMotor("s", List.of(new RouteMotor.Point(0, 9, 0), new RouteMotor.Point(1, 9, 0), new RouteMotor.Point(2, 9, 0),
            new RouteMotor.Point(3, 9, 0)), new RouteMotor.Policy(true, true, true, RoutePlanner.LANDING_MAX));
    }

    private static final RouteMotor.Pose HERE = new RouteMotor.Pose(.5, 9, .5, 0, 0, -90, true, 20);

    private static double forward(RouteMotor motor, RouteGeometry world, double... other) {
        motor.others(other.length == 0 ? List.of() : List.of(other));
        return motor.tick(HERE, world).forward();
    }

    @Test
    void itWaitsUntilTheNarrowSpotAheadIsFree() {
        var motor = motor();
        assertEquals(0, forward(motor, ledge(), 1.8, 9, .5));
        assertEquals(0, forward(motor, ledge(), 1.8, 9, .5));
        assertEquals(1, forward(motor, ledge()), "he has gone on");
    }

    @Test
    void whoStandsOnFirmGroundIsWalkedBy() {
        assertEquals(1, forward(motor(), ground(), 1.8, 9, .5));
    }

    /** Three bodies in one mine waited for each other: rock on both sides counted as nothing to stand on. */
    @Test
    void inATunnelNobodyFalls() {
        var tunnel = new RouteGeometry(new TestWorld(-2, 9, 0, 14, -2, 2).fill(STONE, -2, 9, 0, 14, -2, 2).clear(-2, 9, 9, 10, 0, 0));
        assertEquals(1, forward(motor(), tunnel, 1.8, 9, .5));
    }

    /** On winding stairs of slabs nobody falls: seven bots of the tower waited for each other there for 16,000 ticks (live, December 31). */
    @Test
    void onStairsOfSlabsNobodyFalls() {
        var world = new TestWorld(-2, 9, 0, 14, -2, 2).fill(STONE, -2, 9, 0, 6, -2, 2);
        for (int x = -2; x <= 9; x++) for (int z = -2; z <= 2; z++) world.slab(x, z == 0 ? 8 : 7, z);
        var motor = new RouteMotor("s", List.of(new RouteMotor.Point(0, 8.5, 0), new RouteMotor.Point(1, 8.5, 0), new RouteMotor.Point(2, 8.5, 0),
            new RouteMotor.Point(3, 8.5, 0)), new RouteMotor.Policy(true, true, true, RoutePlanner.LANDING_MAX));
        motor.others(List.of(new double[] {1.8, 8.5, .5}));
        assertEquals(1, motor.tick(new RouteMotor.Pose(.5, 8.5, .5, 0, 0, -90, true, 20), new RouteGeometry(world)).forward());
    }

    @Test
    void whoIsBehindIsNotWaitedFor() {
        assertEquals(1, forward(motor(), ledge(), -1.2, 9, .5));
    }

    @Test
    void whenHeStaysAnotherWayIsLookedFor() {
        var motor = motor();
        for (int i = 0; i < 61; i++) forward(motor, ledge(), 1.8, 9, .5);
        assertEquals("needs_replan", motor.status().get("state"));
        assertEquals(RouteMotor.BODY_AHEAD, motor.status().get("reason"));
    }
}
