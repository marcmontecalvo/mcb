package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A swept-geometry stop says where the motor gave up: the check that refused (site), the route step, its two
 * points, and the body's pose then. Without it a pond's 109 stops in one run read as one reason with no place.
 */
class RouteMotorStopDetailTest {
    private static final RouteMotor.Policy WALK = new RouteMotor.Policy(true, true, true, 3, false, true);
    private static final RouteMotor.Policy SWIM = new RouteMotor.Policy(true, true, true, 3, true, true);

    /** Every stance known and nothing ever clears the sweep. */
    private static final RouteMotor.Geometry BLOCKED = new RouteMotor.Geometry() {
        @Override public boolean standable(RouteMotor.Point p) { return true; }
        @Override public boolean safe(RouteMotor.Pose pose, RouteMotor.Point dst, double originY,
                                      double distance, boolean jumping, int maxDrop) { return false; }
    };

    private static RouteMotor motor(RouteMotor.Policy policy, RouteMotor.Point... points) {
        return new RouteMotor("detail", List.of(points), policy);
    }

    private static String detail(RouteMotor motor) {
        assertEquals("needs_replan", motor.status().get("state"), String.valueOf(motor.status()));
        assertEquals("route_swept_geometry_unknown_or_unsafe", motor.status().get("reason"));
        return (String) motor.status().get("detail");
    }

    private static void assertHas(String detail, String... parts) {
        for (String part : parts) assertTrue(detail.contains(part), part + " in " + detail);
    }

    @Test
    void aBlockedWalkSweepNamesTheSiteTheStepAndThePose() {
        var motor = motor(WALK, new RouteMotor.Point(0, 64, 0), new RouteMotor.Point(1, 64, 0));
        motor.tick(new RouteMotor.Pose(.5, 64, .5, .01, -.02, -90, true, 20), BLOCKED);
        assertEquals("site=walk step=1 from=0,64,0 to=1,64,0 at=0.50,64.00,0.50 v=0.01,-0.02 grounded=true wet=false",
                detail(motor));
    }

    @Test
    void anOffCentreBodyThatCannotRecentreNamesTheRecentre() {
        var motor = motor(WALK, new RouteMotor.Point(0, 64, 0), new RouteMotor.Point(1, 64, 0));
        motor.tick(new RouteMotor.Pose(.8, 64, .5, 0, 0, -90, true, 20), BLOCKED);
        assertHas(detail(motor), "site=recentre", "step=1", "at=0.80,64.00,0.50");
    }

    @Test
    void aBlockedSwimNamesTheSwimAndTheWetPose() {
        var surface = new RouteMotor.Geometry() {
            @Override public boolean standable(RouteMotor.Point p) { return false; }
            @Override public boolean safe(RouteMotor.Pose pose, RouteMotor.Point dst, double originY,
                                          double distance, boolean jumping, int maxDrop) { return false; }
            @Override public boolean swimSurface(RouteMotor.Point p) { return true; }
        };
        var motor = motor(SWIM, new RouteMotor.Point(-20, 62, 70), new RouteMotor.Point(-19, 62, 70));
        motor.tick(new RouteMotor.Pose(-19.5, 61.8, 70.5, 0, 0, -90, false, 20, true), surface);
        assertHas(detail(motor), "site=swim", "from=-20,62,70", "to=-19,62,70", "at=-19.50,61.80,70.50",
                "grounded=false", "wet=true");
    }

    @Test
    void aBlockedDiveNamesTheDive() {
        var underwater = new RouteMotor.Geometry() {
            @Override public boolean standable(RouteMotor.Point p) { return false; }
            @Override public boolean safe(RouteMotor.Pose pose, RouteMotor.Point dst, double originY,
                                          double distance, boolean jumping, int maxDrop) { return false; }
            @Override public boolean submergedStance(RouteMotor.Point p) { return true; }
        };
        var motor = motor(SWIM, new RouteMotor.Point(0, 60, 0), new RouteMotor.Point(1, 60, 0));
        motor.tick(new RouteMotor.Pose(.5, 60, .5, 0, 0, -90, false, 20, true), underwater);
        assertHas(detail(motor), "site=dive", "wet=true");
    }

    @Test
    void aPlanStepFromAHalfBlockStanceKeepsItsHeight() {
        var motor = motor(WALK, new RouteMotor.Point(0, 64.5, 0), new RouteMotor.Point(1, 64.5, 0));
        motor.tick(new RouteMotor.Pose(.5, 64.5, .5, 0, 0, -90, true, 20), BLOCKED);
        assertHas(detail(motor), "from=0,64.5,0", "to=1,64.5,0");
    }

    @Test
    void aRunningRouteAndAnyOtherStopCarryNoDetail() {
        var motor = motor(WALK, new RouteMotor.Point(0, 64, 0), new RouteMotor.Point(1, 64, 0));
        assertEquals("", motor.status().get("detail"));
        motor.stop("replaced");
        assertEquals("", motor.status().get("detail"));

        var gone = motor(WALK, new RouteMotor.Point(0, 64, 0), new RouteMotor.Point(1, 64, 0));
        gone.tick(new RouteMotor.Pose(.5, 64, .5, 0, 0, -90, true, 20), new RouteMotor.Geometry() {
            @Override public boolean standable(RouteMotor.Point p) { return false; }
            @Override public boolean safe(RouteMotor.Pose pose, RouteMotor.Point dst, double originY,
                                          double distance, boolean jumping, int maxDrop) { return true; }
        });
        assertEquals("route_target_unknown_or_changed", gone.status().get("reason"));
        assertEquals("", gone.status().get("detail"));
    }
}
