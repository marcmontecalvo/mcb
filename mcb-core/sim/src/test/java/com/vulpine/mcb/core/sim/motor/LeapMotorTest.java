package com.vulpine.mcb.core.sim.motor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.Leap;
import com.vulpine.mcb.core.nav.LeapOrder;
import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** The leaps over the simulator's physics, which replays the recorded moves of the live game exactly. */
class LeapMotorTest {
    private static final String STONE = "minecraft:stone", AIR = "minecraft:air";
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Solid ground from y 60 up to 63 round the start. */
    private static MotorRig ground() {
        MotorRig rig = new MotorRig();
        rig.world.fill(new Box(new Cell(-12, 30, -12), new Cell(12, 90, 12)), AIR);
        rig.world.fill(new Box(new Cell(-12, 60, -12), new Cell(12, 63, 12)), STONE);
        return rig;
    }

    private static MotorStatus leap(MotorRig rig, Leap kind, Spot from, Spot to) {
        assertEquals("", rig.motors.startLeap(new LeapOrder("l", kind, from, to, MotorRig.MOVES)));
        return rig.run(130);
    }

    private static void stands(MotorRig rig, Spot at) {
        assertEquals(at.y(), rig.player.y(), 1e-6);
        assertTrue(rig.player.onGround());
        assertEquals(at.x(), (int) Math.floor(rig.player.x()), "x " + rig.player.x());
        assertEquals(at.z(), (int) Math.floor(rig.player.z()), "z " + rig.player.z());
        assertEquals(0, rig.player.hurt(), "unhurt");
    }

    @Test
    void aSprintJumpCrossesThreeOpenCellsEveryWay() {
        for (int[] d : SIDES) for (double off : new double[] {0, .15, -.15}) {
            MotorRig rig = ground();
            for (int i = 1; i <= 3; i++) for (int side = -12; side <= 12; side++) {
                rig.world.fill(new Box(new Cell(d[0] * i + d[1] * side, 60, d[1] * i + d[0] * side), new Cell(d[0] * i + d[1] * side, 63, d[1] * i + d[0] * side)), AIR);
            }
            rig.player.place(.5 + off, 64, .5 + off);
            rig.settle();
            MotorStatus s = leap(rig, Leap.GAP, new Spot(0, 64, 0), new Spot(4 * d[0], 64, 4 * d[1]));
            assertEquals("", s.reason());
            assertEquals(MotorStatus.State.DONE, s.state());
            assertTrue((rig.player.x() - .5) * d[0] + (rig.player.z() - .5) * d[1] > 3.2);
        }
    }

    @Test
    void aWindChargeLiftsTheBodyOntoEveryLedgeItReaches() {
        var took = new StringBuilder();
        for (int rise = Leap.WIND_MIN; rise <= Leap.windMax(); rise++) for (int[] d : SIDES) {
            MotorRig rig = ground().give("minecraft:wind_charge", 2).settle();
            // one block wide, with nothing behind it: the body must not fly over it
            rig.world.fill(new Box(new Cell(d[0], 64, d[1]), new Cell(d[0], 63 + rise, d[1])), STONE);
            Spot ledge = new Spot(d[0], 64 + rise, d[1]);
            MotorStatus s = leap(rig, Leap.WIND, new Spot(0, 64, 0), ledge);
            assertEquals("", s.reason(), "rise " + rise);
            for (int i = 0; i < 20; i++) rig.tick();
            stands(rig, ledge);
            assertEquals(1, rig.items.get("minecraft:wind_charge"));
            if (d == SIDES[0]) took.append(rise).append(':').append(rig.ticks).append(' ');
        }
        System.out.println("wind jump ticks " + took);
    }

    @Test
    void aBodyLandsOnTheWaterItPoursAndTakesItAlong() {
        var took = new StringBuilder();
        for (int drop = Leap.CLUTCH_MIN; drop <= 20; drop++) for (int[] d : SIDES) for (double off : new double[] {0, .15, -.15}) {
            MotorRig rig = ground().give("minecraft:water_bucket", 1);
            rig.world.fill(new Box(new Cell(0, 64, 0), new Cell(0, 63 + drop, 0)), STONE);
            rig.player.place(.5 + off, 64 + drop, .5 + off);
            rig.settle();
            Spot down = new Spot(d[0], 64, d[1]);
            MotorStatus s = leap(rig, Leap.CLUTCH, new Spot(0, 64 + drop, 0), down);
            String what = "drop " + drop + " " + d[0] + "," + d[1] + " off " + off;
            assertEquals("", s.reason(), what);
            for (int i = 0; i < 10; i++) rig.tick();
            assertEquals(0, rig.player.hurt(), what);
            stands(rig, down);
            assertEquals(1, rig.items.get("minecraft:water_bucket"), what);
            assertEquals(AIR, rig.state(d[0], 64, d[1]), what);
            if (d == SIDES[0] && off == 0) took.append(drop).append(':').append(rig.ticks).append(' ');
        }
        System.out.println("water landing ticks " + took);
    }

    @Test
    void whatTheGroundOrTheBagForbidsIsRefusedBeforeTheBodyLeavesIt() {
        Spot from = new Spot(0, 64, 0), up = new Spot(1, 70, 0);
        MotorRig rig = ground().settle();
        rig.world.fill(new Box(new Cell(1, 64, 0), new Cell(1, 69, 0)), STONE);
        assertEquals("leap_no_charge", leap(rig, Leap.WIND, from, up).reason());
        rig.give("minecraft:wind_charge", 1).block(-1, 64, 1, "minecraft:lever[face=floor,facing=north,powered=false]");
        assertEquals("leap_geometry_changed_or_unknown", leap(rig, Leap.WIND, from, up).reason());
        rig.block(-1, 64, 1, AIR).block(0, 72, 0, STONE);
        assertEquals("leap_geometry_changed_or_unknown", leap(rig, Leap.WIND, from, up).reason());

        MotorRig high = ground().settle();
        high.world.fill(new Box(new Cell(0, 64, 0), new Cell(0, 83, 0)), STONE);
        high.player.place(.5, 84, .5);
        high.settle();
        Spot top = new Spot(0, 84, 0), down = new Spot(1, 64, 0);
        assertEquals("leap_no_water", leap(high, Leap.CLUTCH, top, down).reason());
        high.give("minecraft:water_bucket", 1);
        high.fall = high.fall.withHealth(17);
        assertEquals("leap_miss_would_kill", leap(high, Leap.CLUTCH, top, down).reason());
        assertEquals(0, high.uses);
        assertEquals("leap_shape", high.motors.startLeap(new LeapOrder("l", Leap.WIND, from, new Spot(1, 65, 0), MotorRig.MOVES)));
    }

    /** A stop in the air reaches whoever gave the order at once; the body still pours, lands and takes the water back. */
    @Test
    void aLeapStoppedInTheAirIsLandedFirst() {
        MotorRig rig = ground().give("minecraft:water_bucket", 1);
        rig.world.fill(new Box(new Cell(0, 64, 0), new Cell(0, 79, 0)), STONE);
        rig.player.place(.5, 80, .5);
        rig.settle();
        rig.motors.startLeap(new LeapOrder("l", Leap.CLUTCH, new Spot(0, 80, 0), new Spot(1, 64, 0), MotorRig.MOVES));
        for (int i = 0; i < 100 && rig.player.y() > 75; i++) rig.tick();
        assertTrue(rig.player.y() < 76);
        rig.motors.cancel("stop");
        assertEquals("stop", rig.motors.status().reason());
        rig.run(60);
        assertEquals("stop", rig.motors.status().reason());
        stands(rig, new Spot(1, 64, 0));
        assertEquals(1, rig.items.get("minecraft:water_bucket"));
    }
}
