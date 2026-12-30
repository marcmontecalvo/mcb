package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 3D underwater route following: vertical dives/rises, depth-holding horizontal swim, and depth-aware drowning. */
class RouteMotorDiveTest {
    private static final RouteMotor.Policy SWIM_ONLY = new RouteMotor.Policy(true, true, true, 3, true, false);
    private static final RouteMotor.Policy SWIM_NO_SPRINT = new RouteMotor.Policy(true, false, true, 3, true, false);
    private static final String STONE = "minecraft:stone";

    private static TestWorld ocean() {
        return new TestWorld(-4, 6, 48, 68, -4, 4)
            .fill(STONE, -4, 6, 48, 49, -4, 4)
            .water(-3, 5, 50, 63, -3, 3);
    }

    @Test
    void constructorAcceptsVerticalDiveAndRiseUnderSwimWithoutClimbAndRejectsWithoutSwim() {
        assertDoesNotThrow(() -> new RouteMotor("dive_down",
            List.of(new RouteMotor.Point(0, 64, 0), new RouteMotor.Point(0, 63, 0), new RouteMotor.Point(0, 62, 0)),
            SWIM_ONLY));
        assertDoesNotThrow(() -> new RouteMotor("swim_up",
            List.of(new RouteMotor.Point(0, 61, 0), new RouteMotor.Point(0, 62, 0), new RouteMotor.Point(0, 64 - 1, 0)),
            SWIM_ONLY));
        var noSwim = new RouteMotor.Policy(true, true, true, 3, false, false);
        assertThrows(IllegalArgumentException.class, () -> new RouteMotor("no_swim_dive",
            List.of(new RouteMotor.Point(0, 64, 0), new RouteMotor.Point(0, 63, 0)), noSwim));
    }

    @Test
    void aFloatingBodyThatBobbedUpOverItsStartSetsOffAndOneOnABankDoesNot() {
        var g = new RouteGeometry(ocean());
        var route = List.of(new RouteMotor.Point(0, 61, 0), new RouteMotor.Point(1, 61, 0), new RouteMotor.Point(2, 61, 0));
        var motor = new RouteMotor("bobbed", route, SWIM_ONLY);
        motor.tick(new RouteMotor.Pose(0.5, 63.02, 0.5, 0, 0, -90, false, 20, false), g, FallDamage.Body.HEALTHY);
        assertTrue(motor.active(), String.valueOf(motor.status()));
        for (var pose : List.of(new RouteMotor.Pose(0.5, 63.02, 0.5, 0, 0, -90, true, 20, false),
                new RouteMotor.Pose(0.5, 63.4, 0.5, 0, 0, -90, false, 20, false),
                new RouteMotor.Pose(-1.5, 63.02, 0.5, 0, 0, -90, false, 20, false))) {
            motor = new RouteMotor("away", route, SWIM_ONLY);
            motor.tick(pose, g, FallDamage.Body.HEALTHY);
            assertEquals("route_start_displaced", motor.status().get("reason"), pose::toString);
        }
    }

    @Test
    void verticalDiveCentersHorizontallyThenSneaksDownWithoutJump() {
        var g = new RouteGeometry(ocean());
        var motor = new RouteMotor("down",
            List.of(new RouteMotor.Point(0, 63, 0), new RouteMotor.Point(0, 62, 0), new RouteMotor.Point(0, 61, 0)),
            SWIM_ONLY);
        // Off-center by > 0.22: steers horizontally toward (0.5, 0.5) first.
        var align = motor.tick(new RouteMotor.Pose(0.85, 62.9, 0.5, 0, 0, -90, false, 20, true), g, FallDamage.Body.HEALTHY);
        assertTrue(motor.active(), String.valueOf(motor.status()));
        assertTrue(align.forward() > 0, "centers horizontally before sinking: " + align);
        assertFalse(align.jump());

        // Centered in column: sneaks straight down with no jump.
        var sink = motor.tick(new RouteMotor.Pose(0.5, 62.85, 0.5, 0, 0, 0, false, 20, true), g, FallDamage.Body.HEALTHY);
        assertTrue(motor.active());
        assertEquals(0.0, sink.forward(), 1e-9);
        assertFalse(sink.jump());
        assertTrue(sink.sneak(), "holds sneak to dive down: " + sink);
    }

    @Test
    void verticalRiseHoldsJumpAndRisesIntoSurfaceStanceWithoutFalseStall() {
        var g = new RouteGeometry(ocean());
        var motor = new RouteMotor("up",
            List.of(new RouteMotor.Point(0, 60, 0), new RouteMotor.Point(0, 61, 0),
                new RouteMotor.Point(0, 62, 0), new RouteMotor.Point(0, 63, 0), new RouteMotor.Point(0, 64, 0)),
            SWIM_ONLY);
        // Climb vertically 0.14/tick for 50 ticks (stalled must not trigger on pure vertical progress!)
        double y = 60.0;
        for (int t = 0; t < 40 && motor.active(); t++) {
            var in = motor.tick(new RouteMotor.Pose(0.5, y, 0.5, 0, 0, 0, false, 20, true), g, FallDamage.Body.HEALTHY);
            if (motor.active()) {
                assertTrue(in.jump(), "vertical rise holds jump at tick " + t + " y=" + y);
                assertFalse(in.sneak());
                y += 0.12;
            }
        }
        assertEquals("done", motor.status().get("state"), String.valueOf(motor.status()));
    }

    @Test
    void horizontalUnderwaterSwimAdjustsDepthCleanly() {
        var g = new RouteGeometry(ocean());
        var motor = new RouteMotor("horiz",
            List.of(new RouteMotor.Point(0, 58, 0), new RouteMotor.Point(1, 58, 0), new RouteMotor.Point(2, 58, 0)),
            SWIM_NO_SPRINT);

        var level = motor.tick(new RouteMotor.Pose(0.5, 58.1, 0.5, 0, 0, -90, false, 20, true), g, FallDamage.Body.HEALTHY);
        assertTrue(motor.active());
        assertTrue(level.forward() > 0);
        assertFalse(level.sprint(), "a policy without sprint never sprints");
        assertFalse(level.jump());
        assertFalse(level.sneak(), "within neutral depth band");

        var tooLow = motor.tick(new RouteMotor.Pose(0.7, 57.7, 0.5, 0, 0, -90, false, 20, true), g, FallDamage.Body.HEALTHY);
        assertTrue(tooLow.jump(), "rises when below target.y - 0.15");
        assertFalse(tooLow.sneak());

        var tooHigh = motor.tick(new RouteMotor.Pose(0.9, 58.5, 0.5, 0, 0, -90, false, 20, true), g, FallDamage.Body.HEALTHY);
        assertFalse(tooHigh.jump());
        assertTrue(tooHigh.sneak(), "sinks when above target.y + 0.35");
    }

    @Test
    void aFarRouteUnderwaterIsSprintSwum() {
        // Vanilla LocalPlayer: a sprint begun with the eyes under water keeps going as a swim, so a body that has
        // to cover water sprints under it (a head-out body cannot sprint at all).
        var g = new RouteGeometry(ocean());
        var motor = new RouteMotor("far",
            List.of(new RouteMotor.Point(0, 58, 0), new RouteMotor.Point(1, 58, 0), new RouteMotor.Point(2, 58, 0),
                new RouteMotor.Point(3, 58, 0)),
            SWIM_ONLY);
        var in = motor.tick(new RouteMotor.Pose(0.5, 58.1, 0.5, 0, 0, -90, false, 20, true), g, FallDamage.Body.HEALTHY);
        assertTrue(in.sprint(), "sprint-swims while a stretch of water is ahead");
        assertFalse(in.jump());
        var low = new RouteMotor("lowfood", List.of(new RouteMotor.Point(0, 58, 0), new RouteMotor.Point(1, 58, 0),
            new RouteMotor.Point(2, 58, 0), new RouteMotor.Point(3, 58, 0)), SWIM_ONLY);
        assertFalse(low.tick(new RouteMotor.Pose(0.5, 58.1, 0.5, 0, 0, -90, false, 6, true), g, FallDamage.Body.HEALTHY).sprint(),
            "no sprint at food 6 or under");
    }

    @Test
    void breathAwareDrowningTriggersEarlierWhenDeepAndIgnoresWaterBreathing() {
        // At 160 air: safe at shallow depth 2 (ascent=16 ticks -> limit=35+16=51), drowning at depth 16 (ascent=128 -> limit=35+128=163).
        var midAir = Breath.Body.FULL.withAir(160);
        assertFalse(RouteMotor.drowning(true, midAir, 16.0));
        assertTrue(RouteMotor.drowning(true, midAir, 128.0));
        assertFalse(RouteMotor.drowning(false, midAir, 128.0), "head out of water never drowns");

        var wb = Breath.Body.from(40, 300, 0,
            Vitals.FULL.withEffects(List.of(new Vitals.Effect("minecraft:water_breathing", 0, -1))));
        assertFalse(RouteMotor.drowning(true, wb, 200.0), "water breathing suppresses drowning trigger");
    }
}
