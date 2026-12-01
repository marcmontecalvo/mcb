package com.vulpine.mcb.route;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The motor driven from outside its package, as the simulator drives it over a simulated player. */
class RouteMotorPublicApiTest {
    private static final RouteMotor.Policy POLICY = new RouteMotor.Policy(true, true, true, 3, true, true);
    private static final Map<String, Object> AIR = Map.of("block", "minecraft:air", "state", "minecraft:air",
        "fluid", "minecraft:empty", "collision_boxes", List.of(), "properties", Map.of());
    private static final Map<String, Object> STONE = Map.of("block", "minecraft:stone", "state", "minecraft:stone",
        "fluid", "minecraft:empty", "collision_boxes", List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)), "properties", Map.of());

    private static RouteGeometry floor() {
        return new RouteGeometry((x, y, z) -> y < 64 ? STONE : AIR);
    }

    private static RouteMotor.Pose at(double x, double z, boolean inWater) {
        return new RouteMotor.Pose(x, 64, z, 0, 0, -90, true, 20, inWater);
    }

    @Test
    void walksForwardTowardItsTargetAndReportsWhereItIs() {
        var motor = new RouteMotor("r1", List.of(new RouteMotor.Point(0, 64, 0), new RouteMotor.Point(1, 64, 0)), POLICY, false, .2);
        assertTrue(motor.active());
        RouteMotor.Input input = motor.tick(at(.5, .5, false), floor(), FallDamage.Body.HEALTHY);
        assertEquals(1, input.forward(), 1e-9);
        assertFalse(input.jump() || input.sneak());
        assertEquals("following", motor.status().get("state"));
        assertEquals(1, motor.status().get("next_index"));
    }

    @Test
    void stopsWithTheReasonItIsGiven() {
        var motor = new RouteMotor("r1", List.of(new RouteMotor.Point(0, 64, 0), new RouteMotor.Point(1, 64, 0)), POLICY, false, .2);
        motor.stop("replaced");
        motor.release();
        assertFalse(motor.active());
        assertEquals("needs_replan", motor.status().get("state"));
        assertEquals("replaced", motor.status().get("reason"));
        assertEquals(RouteMotor.Input.STOP, motor.tick(at(.5, .5, false), floor(), FallDamage.Body.HEALTHY));
    }

    @Test
    void refusesAMalformedRoute() {
        assertThrows(IllegalArgumentException.class, () -> new RouteMotor("r1", List.of(new RouteMotor.Point(0, 64, 0)), POLICY, false, .2));
    }

    @Test
    void theWaterHelpersAnswerWithoutAMotorRunning() {
        assertTrue(RouteMotor.afloat(null, at(.5, .5, true), true, floor()));
        assertFalse(RouteMotor.afloat(null, at(.5, .5, false), false, floor()));
        assertTrue(RouteMotor.drowning(true, 90, 300));
        assertFalse(RouteMotor.drowning(true, 200, 300));
        assertTrue(RouteMotor.surface(at(.5, .5, true), 65.62, floor()).jump());
        assertEquals(-45, RouteMotor.levelPitch(84), 1e-9);
    }
}
