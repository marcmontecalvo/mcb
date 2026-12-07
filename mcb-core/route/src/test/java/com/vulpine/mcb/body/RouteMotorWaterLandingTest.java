package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** A drop past the policy's limit is followed only into known still water over a known floor, and refused at the edge otherwise. */
class RouteMotorWaterLandingTest {
    private static final String STONE = "minecraft:stone";
    private static final int MAX_DROP = 3;

    /** Stone tower (x -4..0) up to standing height 16, ground to y 0, a pond of the given depth beside it (x 1..8). */
    private static TestWorld pond(int floorY, int waterBottom) {
        return new TestWorld(-4, 8, floorY, 45, -3, 3)
                .fill(STONE, -4, 8, floorY, 0, -3, 3).fill(STONE, -4, 0, 1, 15, -3, 3)
                .water(1, 8, waterBottom, 0, -3, 3);
    }

    private static RouteMotor motor(int targetY, boolean swim) {
        var route = List.of(new RouteMotor.Point(0, 16, 0), new RouteMotor.Point(1, targetY, 0));
        return new RouteMotor("drop", route, new RouteMotor.Policy(true, true, true, MAX_DROP, swim, false));
    }

    private static RouteMotor.Pose onTheEdge() {
        return new RouteMotor.Pose(.5, 16, .5, 0, 0, -90, true, 20);
    }

    private static void assertFollows(RouteMotor motor, TestWorld world) {
        var input = motor.tick(onTheEdge(), new RouteGeometry(world), FallDamage.Body.HEALTHY);
        assertEquals("following", motor.status().get("state"), String.valueOf(motor.status()));
        assertTrue(input.forward() > 0, "walks off the edge: " + input);
    }

    private static void assertRefused(RouteMotor motor, TestWorld world) {
        var input = motor.tick(onTheEdge(), new RouteGeometry(world), FallDamage.Body.HEALTHY);
        assertEquals(RouteMotor.Input.STOP, input);
        assertEquals("needs_replan", motor.status().get("state"));
        assertEquals("route_drop_requires_water", motor.status().get("reason"));
    }

    @Test
    void aDropPastTheLimitIntoDeepStillWaterOverAKnownFloorIsFollowed() {
        assertFollows(motor(1, true), pond(-3, -1));
    }

    @Test
    void theSameDropOntoDryGroundIsRefused() {
        var dry = new TestWorld(-4, 8, -3, 45, -3, 3).fill(STONE, -4, 8, -3, 0, -3, 3).fill(STONE, -4, 0, 1, 15, -3, 3);
        assertRefused(motor(1, true), dry);
    }

    @Test
    void aBodyThatMayNotSwimIsNotOfferedTheRouteAtAll() {
        var e = assertThrows(IllegalArgumentException.class, () -> motor(1, false));
        assertEquals("route_edge_permission", e.getMessage());
    }

    @Test
    void waterOverNoKnownFloorIsNotALanding() {
        // The pond runs to the bottom of the known world: nothing is known to stop the fall under it.
        var bottomless = new TestWorld(-4, 8, -1, 45, -3, 3).fill(STONE, -4, 0, 1, 15, -3, 3).water(1, 8, -1, 0, -3, 3);
        assertRefused(motor(1, true), bottomless);
    }

    @Test
    void offALilyPadOntoTheDeepWaterBesideItIsFollowed() {
        // The pad at (0, 1, 0) on a pond three deep; the planner's step off it lands on the surface 3/32 lower.
        var world = new TestWorld(-4, 8, -3, 45, -3, 3).fill(STONE, -4, 8, -3, -3, -3, 3).water(-4, 8, -2, 0, -3, 3).lilyPad(0, 1, 0);
        double pad = 1 + 3 / 32.0;
        var route = List.of(new RouteMotor.Point(0, pad, 0), new RouteMotor.Point(1, 1, 0));
        var motor = new RouteMotor("off_pad", route, new RouteMotor.Policy(true, true, true, MAX_DROP, true, false));
        var input = motor.tick(new RouteMotor.Pose(.5, pad, .5, 0, 0, -90, true, 20), new RouteGeometry(world), FallDamage.Body.HEALTHY);
        assertEquals("following", motor.status().get("state"), String.valueOf(motor.status()));
        assertTrue(input.forward() > 0, "steps off the pad: " + input);
    }

    @Test
    void theRouteOffAPadOnADeepPondIsPlanned() {
        var world = new TestWorld(-4, 8, -3, 45, -3, 3).fill(STONE, -4, 8, -3, -3, -3, 3).water(-4, 3, -2, 0, -3, 3)
                .fill(STONE, 4, 8, -2, 0, -3, 3).lilyPad(0, 1, 0);
        var planner = new RoutePlanner(world, new RoutePlanner.Node(0, 1 + 3 / 32.0, 0), new RoutePlanner.Node(6, 1, 0), 0,
                RoutePlanner.LANDING_MAX, true).withMoves(true, true).withPolicy(true, true, true, true, true, 4);
        var result = planner.search(10_000);
        assertEquals("reached", result.status(), "expanded " + planner.expanded());
        assertEquals(new RoutePlanner.Node(1, 1, 0), result.route().get(1), "off the pad onto the surface: " + result.route());
    }

    @Test
    void aDropWithinTheLimitNeedsNoWater() {
        var route = List.of(new RouteMotor.Point(0, 3, 0), new RouteMotor.Point(1, 1, 0));
        var motor = new RouteMotor("drop", route, new RouteMotor.Policy(true, true, true, MAX_DROP, true, false));
        var world = new TestWorld(-4, 8, -3, 45, -3, 3).fill(STONE, -4, 8, -3, 0, -3, 3).fill(STONE, -4, 0, 1, 2, -3, 3);
        motor.tick(new RouteMotor.Pose(.5, 3, .5, 0, 0, -90, true, 20), new RouteGeometry(world), FallDamage.Body.HEALTHY);
        assertEquals("following", motor.status().get("state"), String.valueOf(motor.status()));
    }
}
