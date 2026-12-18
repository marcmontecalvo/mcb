package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A sideways drop into scaffolding is a drop like any other, although scaffolding is climbable. */
class RouteMotorTest {
    private static final Map<String, Object> SCAFFOLD = Map.of("block", "minecraft:scaffolding", "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0, .875, .125, 1, 1, .875)),
            "properties", Map.of("bottom", "false", "distance", "0"));

    /** A stone tower at x -4..0 up to standing height {@code top}, and scaffolding at (1, 64, 0) beside it. */
    private static RouteGeometry beside(int top) {
        var world = new TestWorld(-4, 4, 60, 80, -3, 3).fill("minecraft:stone", -4, 4, 60, 63, -3, 3)
                .fill("minecraft:stone", -4, 0, 64, top - 1, -3, 3);
        return new RouteGeometry((x, y, z) -> x == 1 && y == 64 && z == 0 ? SCAFFOLD : world.cell(x, y, z));
    }

    private static RouteMotor motor(int sourceY, int maxDrop, boolean swim) {
        var route = List.of(new RouteMotor.Point(0, sourceY, 0), new RouteMotor.Point(1, 64, 0));
        return new RouteMotor("down", route, new RouteMotor.Policy(true, true, true, maxDrop, swim, true));
    }

    private static RouteMotor.Pose standing(double y) {
        return new RouteMotor.Pose(.5, y, .5, 0, 0, -90, true, 20);
    }

    private static void assertStops(RouteMotor motor, RouteMotor.Input input, String reason) {
        assertEquals(RouteMotor.Input.STOP, input);
        assertEquals("needs_replan", motor.status().get("state"));
        assertEquals(reason, motor.status().get("reason"));
    }

    @Test
    void aSidewaysDropPastTheLimitIntoScaffoldingIsRefused() {
        var motor = motor(70, 3, true);
        assertStops(motor, motor.tick(standing(70), beside(70), FallDamage.Body.HEALTHY), "route_drop_requires_water");
    }

    @Test
    void aSidewaysDropIntoScaffoldingThatHurtsTooMuchIsRefused() {
        var motor = motor(70, RoutePlanner.LANDING_MAX, false);
        assertStops(motor, motor.tick(standing(70), beside(70), FallDamage.Body.HEALTHY.withHealth(8)), "route_drop_hurts");
    }

    @Test
    void theRimEntryOneDownIntoScaffoldingIsStillFollowed() {
        var motor = motor(65, 1, false);
        var input = motor.tick(standing(65), beside(65), FallDamage.Body.HEALTHY.withHealth(8));
        assertEquals("following", motor.status().get("state"), String.valueOf(motor.status()));
        assertTrue(input.forward() > 0, "walks to the rim: " + input);
    }

    private static RouteGeometry scaffoldShaft() {
        var world = new TestWorld(-2, 2, 62, 70, -2, 2).fill("minecraft:stone", -2, 2, 62, 63, -2, 2);
        return new RouteGeometry((x, y, z) -> x == 0 && (y == 64 || y == 65) && z == 0 ? SCAFFOLD : world.cell(x, y, z));
    }

    @Test
    void aVerticalScaffoldingBounceStopsWithNoProgress() {
        var geometry = scaffoldShaft();
        var route = List.of(new RouteMotor.Point(0, 66, 0), new RouteMotor.Point(0, 65, 0));
        var motor = new RouteMotor("shaft", route, new RouteMotor.Policy(true, true, true, 3, false, true));
        for (int t = 0; t < 35; t++) {
            double y = t == 0 ? 66.0 : (t % 2 == 1 ? 65.92 : 66.15);
            var input = motor.tick(new RouteMotor.Pose(.3, y, .3, 0, 0, 0, t == 0, 20), geometry, FallDamage.Body.HEALTHY);
            if (!motor.active()) {
                assertStops(motor, input, "route_no_progress");
                return;
            }
        }
        assertStops(motor, RouteMotor.Input.STOP, "route_no_progress");
    }

    @Test
    void aSteadyVerticalScaffoldingDescentReachesDone() {
        var geometry = scaffoldShaft();
        var route = List.of(new RouteMotor.Point(0, 66, 0), new RouteMotor.Point(0, 65, 0));
        var motor = new RouteMotor("shaft-ok", route, new RouteMotor.Policy(true, true, true, 3, false, true));
        for (int t = 0; t < 20; t++) {
            double y = Math.max(65.0, 66.0 - 0.15 * t);
            motor.tick(new RouteMotor.Pose(.5, y, .5, 0, 0, 0, t == 0 || y == 65.0, 20), geometry, FallDamage.Body.HEALTHY);
            if (!motor.active()) break;
        }
        assertEquals("done", motor.status().get("state"), String.valueOf(motor.status()));
    }

    @Test
    void diagonalStepIntoOpenTrapdoorDoesNotOvershootOrReverse() {
        var trapdoor = Map.of("block", "minecraft:oak_trapdoor", "fluid", "minecraft:empty",
                "collision_boxes", List.of(List.of(0.8125, 0, 0, 1, 1, 1)));
        var world = new TestWorld(-12, -7, 67, 72, 60, 64).fill("minecraft:stone", -12, -7, 67, 68, 60, 64);
        var geometry = new RouteGeometry((x, y, z) -> x == -9 && y == 69 && z == 62 ? trapdoor : world.cell(x, y, z));
        var route = List.of(new RouteMotor.Point(-10, 69, 61), new RouteMotor.Point(-9, 69, 62));
        var motor = new RouteMotor("trapdoor", route, new RouteMotor.Policy(true, true, true, 3, false, true));
        var input = motor.tick(new RouteMotor.Pose(-8.91, 69.0, 62.40, 0.06, 0.014, 283.2, true, 20),
                geometry, FallDamage.Body.HEALTHY);
        assertEquals("following", motor.status().get("state"), String.valueOf(motor.status()));
        assertTrue(input.forward() > 0 && Math.abs(input.yaw()) < 5, "should walk straight to target: " + input);
    }

    @Test
    void bendDoesNotLeaveBeforeFullSweepToTargetClears() {
        var target = new RouteMotor.Point(-9, 69, 62);
        var geometry = new RouteMotor.Geometry() {
            @Override public boolean standable(RouteMotor.Point p) { return true; }
            @Override public boolean safe(RouteMotor.Pose pose, RouteMotor.Point dst, double originY,
                                          double distance, boolean jumping, int maxDrop) { return true; }
            @Override public boolean safeDiagonal(RouteMotor.Pose pose, RouteMotor.Point dst, double originY,
                                                  double distance, boolean jumping, int maxDrop) {
                if (!dst.equals(target)) return true;
                if (Math.abs(pose.x() - (-9.31)) < 0.01) return true;
                return distance < 0.55;
            }
        };
        var route = List.of(new RouteMotor.Point(-10, 69, 61), target);
        var motor = new RouteMotor("bend-stay", route, new RouteMotor.Policy(true, true, true, 3, false, true));
        var first = motor.tick(new RouteMotor.Pose(-9.10, 69.0, 61.90, 0.1, 0.1, -45, true, 20),
                geometry, FallDamage.Body.HEALTHY);
        assertEquals("following", motor.status().get("state"), String.valueOf(motor.status()));
        assertTrue(Math.abs(first.yaw()) > 30, "first tick should steer toward bend: " + first);

        // Second tick has full distance 0.77 (>= 0.55) to target, but short velocity lookahead < 0.55:
        // must keep bending toward (-9.31, 62.31) instead of dropping bend prematurely.
        var second = motor.tick(new RouteMotor.Pose(-9.12, 69.0, 62.05, 0, 0, 27.1, true, 20),
                geometry, FallDamage.Body.HEALTHY);
        assertEquals("following", motor.status().get("state"), String.valueOf(motor.status()));
        assertTrue(Math.abs(second.yaw()) < 30, "should still face bend waypoint, not snap back to target: " + second);
    }

    @Test
    void bendAttemptedAtMostOncePerStepNeverHitsStepDeadline() {
        var target = new RouteMotor.Point(-9, 69, 62);
        var geometry = new RouteMotor.Geometry() {
            @Override public boolean standable(RouteMotor.Point p) { return true; }
            @Override public boolean safe(RouteMotor.Pose pose, RouteMotor.Point dst, double originY,
                                          double distance, boolean jumping, int maxDrop) { return true; }
            @Override public boolean safeDiagonal(RouteMotor.Pose pose, RouteMotor.Point dst, double originY,
                                                  double distance, boolean jumping, int maxDrop) {
                if (!dst.equals(target)) return true;
                return Math.abs(pose.x() - (-9.31)) < 0.01 || Math.abs(pose.x() - (-9.20)) < 0.01;
            }
        };
        var route = List.of(new RouteMotor.Point(-10, 69, 61), target);
        var motor = new RouteMotor("bend-once", route, new RouteMotor.Policy(true, true, true, 3, false, true));
        for (int t = 0; t < 205 && motor.active(); t++) {
            var pose = t % 2 == 0
                    ? new RouteMotor.Pose(-9.10, 69.0, 61.90, 0, 0, -45, true, 20)
                    : new RouteMotor.Pose(-9.20, 69.0, 62.20, 0, 0, 27, true, 20);
            motor.tick(pose, geometry, FallDamage.Body.HEALTHY);
        }
        assertFalse(motor.active(), "motor should have terminated before looping to 205 ticks");
        assertNotEquals("route_step_deadline", motor.status().get("reason"), String.valueOf(motor.status()));
        assertTrue(((Number) motor.status().get("motor_ticks")).intValue() <= 100, String.valueOf(motor.status()));
    }
}
