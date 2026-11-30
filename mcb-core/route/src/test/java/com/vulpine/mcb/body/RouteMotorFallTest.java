package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The motor re-checks a drop with the health the body has at the moment it steps off. */
class RouteMotorFallTest {
    private static final String STONE = "minecraft:stone";

    private static TestWorld tower(int topY) {
        return new TestWorld(-4, 8, -3, 45, -3, 3).fill(STONE, -4, 8, -3, 0, -3, 3).fill(STONE, -4, 0, 1, topY, -3, 3);
    }

    private static RouteMotor motor(int sourceY) {
        var route = List.of(new RouteMotor.Point(0, sourceY, 0), new RouteMotor.Point(1, 1, 0));
        return new RouteMotor("fall", route, new RouteMotor.Policy(true, true, true, RoutePlanner.LANDING_MAX));
    }

    private static RouteMotor.Pose standing(double y) {
        return new RouteMotor.Pose(.5, y, .5, 0, 0, -90, true, 20);
    }

    @Test
    void aSixDropAtHealthEightStopsWhileTheBodyStillStandsOnTheSource() {
        var world = new RouteGeometry(tower(6));
        var motor = motor(7);
        var input = motor.tick(standing(7), world, FallDamage.Body.HEALTHY.withHealth(8));
        assertEquals(RouteMotor.Input.STOP, input);
        assertEquals("needs_replan", motor.status().get("state"));
        assertEquals("route_drop_hurts", motor.status().get("reason"));
    }

    @Test
    void theSameDropAtFullHealthIsFollowed() {
        var world = new RouteGeometry(tower(6));
        var motor = motor(7);
        var input = motor.tick(standing(7), world, FallDamage.Body.HEALTHY);
        assertEquals("following", motor.status().get("state"));
        assertTrue(input.forward() > 0, "walks off the edge: " + input);
    }

    @Test
    void onceAirborneTheMotorNeverStopsForTheDrop() {
        var world = new RouteGeometry(tower(6));
        var motor = motor(7);
        motor.tick(standing(7), world, FallDamage.Body.HEALTHY);
        var falling = new RouteMotor.Pose(1.5, 5, .5, .2, 0, -90, false, 20);
        motor.tick(falling, world, FallDamage.Body.HEALTHY.withHealth(7));
        assertEquals("following", motor.status().get("state"));
    }

    @Test
    void theTwoArgumentTickIsAHealthyBody() {
        var motor = motor(7);
        motor.tick(standing(7), new RouteGeometry(tower(6)));
        assertEquals("following", motor.status().get("state"));
    }
}
