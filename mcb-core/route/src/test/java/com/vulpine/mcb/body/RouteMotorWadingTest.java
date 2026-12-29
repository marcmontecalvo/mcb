package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A body in one block of water with a floor and its head in air wades: it walks, as a player does (Python
 * water_movement.py, "wading is not floating"). Only a stance with water at the head is swum in 3D. House-large run
 * 20261218T031832897825Z: 148 of 152 swept stops were bank-to-wading steps refused as dives, because the dive sweep asks
 * for open water from the wading floor up and the bank block is in that span.
 */
class RouteMotorWadingTest {
    private static final RouteMotor.Policy SWIM = new RouteMotor.Policy(true, true, true, 3, true, false);
    private static final String STONE = "minecraft:stone";
    private static final double EAST = -90;  // yaw facing +x

    /** Stone to y62 (stance y63), with a wading strip at x 1..2: floor y61, water y62, air above. A deep hole at x 5. */
    private static TestWorld pond() {
        return new TestWorld(-2, 7, 56, 68, -2, 2)
            .fill(STONE, -2, 7, 56, 62, -2, 2)
            .water(1, 2, 62, 62, -2, 2)
            .water(5, 5, 60, 63, -2, 2);
    }

    private static RouteMotor.Point at(int x, int y) { return new RouteMotor.Point(x, y, 0); }

    @Test
    void aOneDeepCellWithItsHeadInAirIsWadingAndADeepOneIsNot() {
        var g = new RouteGeometry(pond());
        assertTrue(g.wading(at(1, 62)), "floor under the feet, water at the feet, air at the head");
        assertFalse(g.wading(at(0, 63)), "dry ground is not wading");
        assertFalse(g.wading(at(5, 62)), "head under water: swum, not waded");
        assertFalse(g.wading(at(5, 61)), "no floor and the head under water");
        assertTrue(g.submergedStance(at(1, 62)), "it stays a stance a swimming body may hold");
    }

    @Test
    void steppingOffABankIntoWadingWaterWalksDown() {
        var g = new RouteGeometry(pond());
        var motor = new RouteMotor("in", List.of(at(0, 63), at(1, 62), at(2, 62)), SWIM);
        var in = motor.tick(new RouteMotor.Pose(0.5, 63, 0.5, 0, 0, EAST, true, 20, false), g, FallDamage.Body.HEALTHY);
        assertTrue(motor.active(), String.valueOf(motor.status()));
        assertTrue(in.forward() > 0, "walks off the bank: " + in);
        assertFalse(in.sneak(), "no dive sneak on a walk: " + in);
    }

    @Test
    void wadingOutOntoABankJumpsUpTheStep() {
        var g = new RouteGeometry(pond());
        var motor = new RouteMotor("out", List.of(at(2, 62), at(3, 63), at(4, 63)), SWIM);
        var out = motor.tick(new RouteMotor.Pose(2.5, 62, 0.5, 0, 0, EAST, true, 20, true), g, FallDamage.Body.HEALTHY);
        assertTrue(motor.active(), String.valueOf(motor.status()));
        assertTrue(out.forward() > 0, "walks at the bank: " + out);
        assertTrue(out.jump(), "holds jump to rise out of the water: " + out);
    }

    /** 26.4: only a body that holds jump hops out of a fluid (LivingEntity.jumpOutOfFluid), however little it has left to rise. */
    @Test
    void aFloatingBodyHoldsJumpUntilItIsOnTheBank() {
        var g = new RouteGeometry(pond());
        var motor = new RouteMotor("out", List.of(at(2, 62), at(3, 63), at(4, 63)), SWIM);
        var out = motor.tick(new RouteMotor.Pose(2.65, 62.9, 0.5, 0, 0, EAST, false, 20, true), g, FallDamage.Body.HEALTHY);
        assertTrue(motor.active(), String.valueOf(motor.status()));
        assertTrue(out.forward() > 0 && out.jump(), "presses the bank with jump held: " + out);
    }

    @Test
    void aBankAndBackRoundTripThroughTheWadingStripNeverStopsSwept() {
        var g = new RouteGeometry(pond());
        var route = List.of(at(0, 63), at(1, 62), at(2, 62), at(3, 63));
        var motor = new RouteMotor("across", route, SWIM);
        // The body sits at each point in turn, facing the next: no edge of the crossing is refused.
        double[][] poses = {{0.5, 63, 0.5, 0}, {1.5, 62, 0.5, 1}, {2.5, 62, 0.5, 1}};
        for (var p : poses) {
            motor.tick(new RouteMotor.Pose(p[0], p[1], p[2], 0, 0, EAST, true, 20, p[3] == 1), g, FallDamage.Body.HEALTHY);
            assertTrue(motor.active(), "at " + p[0] + ": " + motor.status());
        }
        assertEquals("", String.valueOf(motor.status().getOrDefault("detail", "")));
    }

    @Test
    void aStepFromWadingDownIntoDeepWaterIsStillADive() {
        var g = new RouteGeometry(pond().water(3, 4, 62, 62, -2, 2).clear(3, 4, 63, 63, -2, 2));
        // (4,62) has water at the feet, air at the head, and the deep hole beside it at x 5 whose y62 cell is wet to y63.
        var motor = new RouteMotor("deep", List.of(at(4, 62), at(5, 62)), SWIM);
        var in = motor.tick(new RouteMotor.Pose(4.5, 62, 0.5, 0, 0, EAST, true, 20, true), g, FallDamage.Body.HEALTHY);
        assertTrue(motor.active(), String.valueOf(motor.status()));
        assertFalse(in.sprint(), "a dive never sprints: " + in);
    }
}
