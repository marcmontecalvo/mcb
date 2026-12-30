package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** What the motor asks of the hands and the water. How far a ride really goes is the simulator's TideRideTest. */
class TideMotorTest implements TideMotor.Hands {
    private static final Map<String, Object> WATER = Map.of("block", "minecraft:water", "fluid", "minecraft:water", "fluid_amount", 8,
            "fluid_source", true, "collision_boxes", List.of());
    private static final Map<String, Object> AIR = Map.of("block", "minecraft:air", "fluid", "minecraft:empty", "collision_boxes", List.of());
    private static final Map<String, Object> STONE = Map.of("block", "minecraft:stone", "fluid", "minecraft:empty", "collision_boxes",
            List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)));

    private int end = 60, roof = 80, drawn, throwsMade;
    private boolean draws = true, throwing = true, clear = true;
    private double x = .5, vx;

    private final List<RouteMotor.Point> way = IntStream.rangeClosed(0, 50).mapToObj(i -> new RouteMotor.Point(i, 64, 0)).toList();
    private TideMotor motor = new TideMotor("t", way, 1);

    private RouteGeometry world() {
        return new RouteGeometry((cx, cy, cz) -> cx > end || Math.abs(cz) > 4 || cy < 60 || cy >= roof ? STONE : cy < 64 ? WATER : AIR);
    }

    @Override public boolean draw() { if (draws) drawn = 1; return draws; }
    @Override public int drawn() { return drawn; }
    @Override public void lower() { drawn = 0; }
    @Override public boolean clear(double yaw, double reach) { return clear; }

    @Override
    public boolean loose() {
        if (!throwing) return false;
        drawn = 0;
        throwsMade++;
        vx = 1.5;
        return true;
    }

    /** A tick for a body that floats along +x, looking that way. */
    private TideMotor.Input tick(double yaw) {
        if (drawn > 0) drawn++;
        var in = motor.tick(new TideMotor.Body(x, 63.4, .5, vx, 0, 0, yaw, TideMotor.PITCH, false, true), world(), this);
        x += vx;
        vx *= .88;
        return in;
    }

    private void run(int most) { for (int i = 0; i < most && motor.active(); i++) tick(-90); }

    @Test
    void itThrowsTheBodyDownTheStretchAndEndsShortOfItsEnd() {
        run(400);
        assertEquals("done", motor.status().get("state"));
        assertTrue(throwsMade >= 3, "throws " + throwsMade);
        assertTrue(x > 35 && x < 51, "x " + x);
        assertEquals(0, drawn);
        assertEquals(throwsMade, motor.status().get("throws"));
    }

    @Test
    void itTurnsToTheWayBeforeItLetsGo() {
        for (int i = 0; i < 30; i++) assertEquals(-45, tick(0).turn(), 1e-6);
        assertEquals(0, throwsMade);
    }

    @Test
    void aLowRoofOrAnEarlyBankLeavesNoRoom() {
        assertTrue(TideMotor.opens(world(), way, 0, 3));
        end = 9;
        assertFalse(TideMotor.opens(world(), way, 0, 1));
        end = 60;
        roof = 66;
        assertFalse(TideMotor.opens(world(), way, 0, 1));
        run(100);
        assertEquals(0, throwsMade);
        assertEquals("done", motor.status().get("state"));
    }

    @Test
    void aSlowBodyNeedsLessRoomThanAFastOne() {
        assertTrue(TideMotor.room(3, 0) < TideMotor.room(3, 1));
        assertTrue(TideMotor.room(1, 0) > 8.5); // the first throw of the simulated player
        assertTrue(TideMotor.room(2, 0) > 13.4);
        assertTrue(TideMotor.room(3, 0) > 18.3);
    }

    @Test
    void whatTheGameRefusesEndsTheRide() {
        draws = false;
        run(100);
        assertEquals("tide_draw_refused", motor.status().get("reason"));
        motor = new TideMotor("t", way, 1);
        draws = true;
        throwing = false;
        run(100);
        assertEquals("tide_throw_refused", motor.status().get("reason"));
    }

    @Test
    void somebodyInTheWayIsNotStruck() {
        clear = false;
        run(200);
        assertEquals(0, throwsMade);
        assertEquals("done", motor.status().get("state"));
        assertEquals("crowded", motor.status().get("detail"));
    }

    @Test
    void aStopKeepsItsReason() {
        tick(-90);
        motor.stop("replaced");
        motor.stop("later");
        assertFalse(motor.active());
        assertEquals("replaced", motor.status().get("reason"));
    }

    @Test
    void aWashedUpBodyEndsTheRideAndABodyInTheAirDecidesNothing() {
        end = 5;
        assertTrue(motor.tick(new TideMotor.Body(.5, 66, .5, 1, 0, 0, -90, 0, false, false), world(), this).equals(TideMotor.Input.STOP));
        assertTrue(motor.active());
        motor.tick(new TideMotor.Body(.5, 64, .5, 0, 0, 0, -90, 0, true, false), world(), this);
        assertEquals("done", motor.status().get("state"));
    }

    @Test
    void ordersOfNoUseAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new TideMotor("t", way, 4));
        assertThrows(IllegalArgumentException.class, () -> new TideMotor("t", way.subList(0, 1), 1));
    }
}
