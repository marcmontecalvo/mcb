package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.sim.physics.PhysicsWorld;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Whole flights over the simulator's physics, which replays the recorded flights of the live game exactly. */
class GlideMotorTest {
    /** The height of the ground's surface (the y feet stand at) in a column; {@link Skyline#UNKNOWN} when not loaded. */
    interface Ground { int top(int x, int z); }

    interface Wet { boolean at(int x, int z); }

    /** One flier over made-up ground that is stone up to its surface, or water where {@link #sea} says so. */
    private static final boolean TRACE = System.getenv("GLIDE_TRACE") != null;

    static final class Rig implements GlideMotor.Hands, Skyline {
        final Ground ground;
        final PlayerPhysics player;
        final Random rolls = new Random(5);
        int rockets = 20, lit, ticks, sea = Integer.MIN_VALUE, strength = 1;
        boolean wings = true;
        /** Columns that end in water besides those as low as the sea. */
        Wet wet = (x, z) -> false;
        /** The ground farther from the body than this is not loaded. */
        double loaded = 160;
        long spent, slowest;
        double pitch, highest, least = 1e9;
        GlideMotor motor;

        Rig(Ground ground) {
            this.ground = ground;
            var world = new PhysicsWorld(c -> state(c), ShapeTable.vanilla(), BlockTable.vanilla());
            player = new PlayerPhysics(world, .5, ground.top(0, 0), .5);
            for (int i = 0; i < 3; i++) player.tick(Controls.STOP);
        }

        String state(Cell c) {
            int top = ground.top(c.x(), c.z());
            if (c.y() >= top) return "minecraft:air";
            return fluid(c.x(), c.z()) ? "minecraft:water[level=0]" : "minecraft:stone";
        }

        @Override public boolean fluid(int x, int z) { return ground.top(x, z) <= sea || wet.at(x, z); }

        @Override public int top(int x, int z) {
            return Math.hypot(x - player.x(), z - player.z()) > loaded ? Skyline.UNKNOWN : ground.top(x, z);
        }

        Map<String, Object> cell(int x, int y, int z) {
            String state = state(new Cell(x, y, z));
            boolean water = state.startsWith("minecraft:water"), solid = state.equals("minecraft:stone");
            return Map.of("block", water ? "minecraft:water" : state, "state", state, "fluid", water ? "minecraft:water" : "minecraft:empty",
                    "replaceable", !solid, "properties", water ? Map.of("level", "0") : Map.of(),
                    "collision_boxes", solid ? List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)) : List.of());
        }

        Rig to(int x, int z) {
            motor = new GlideMotor("f", new RouteMotor.Point(x, ground.top(x, z), z), 1000);
            return this;
        }

        void tick() {
            var p = player;
            long began = System.nanoTime();
            var in = motor.tick(new GlideMotor.Body(p.x(), p.y(), p.z(), p.vx(), p.vy(), p.vz(), p.yaw(), pitch, p.onGround(), p.inWater(),
                    p.gliding().flying()), this, this::cell, this);
            long took = System.nanoTime() - began;
            spent += took;
            slowest = Math.max(slowest, took);
            if (TRACE) System.out.printf("trace %d %s y%.1f x%.1f z%.1f vy%.2f v%.2f pitch %.0f->%.0f lit %d%n", ticks, motor.status().get("phase"), p.y(), p.x(), p.z(), p.vy(), Math.hypot(p.vx(), p.vz()), pitch, pitch + in.tilt(), lit);
            pitch = Math.clamp(pitch + in.tilt(), -90, 90);
            p.pitch(pitch);
            p.tick(Controls.STOP.withTurn(in.turn()).withJump(in.jump()));
            ticks++;
            highest = Math.max(highest, p.y());
            if (p.gliding().flying()) least = Math.min(least, p.y() - ground.top((int) Math.floor(p.x()), (int) Math.floor(p.z())));
        }

        Rig run(int most) {
            for (int i = 0; i < most && motor.driving(); i++) tick();
            return this;
        }

        double off(int x, int z) { return Math.hypot(player.x() - x - .5, player.z() - z - .5); }

        String told() {
            return motor.status() + String.format(" at %.1f %.1f %.1f hurt %.1f highest %.0f ticks %d", player.x(), player.y(), player.z(), player.hurt(), highest, ticks);
        }

        void lands() {
            assertFalse(motor.driving(), told());
            assertTrue(player.onGround(), told());
            assertEquals(0, player.hurt(), told());
            assertFalse(player.gliding().elytra(), "the wings are off again");
        }

        @Override public boolean wear() {
            player.gliding().equipElytra(wings);
            return wings;
        }

        @Override public void shed() { player.gliding().equipElytra(false); }

        @Override public int rockets() { return rockets; }

        @Override public boolean light() {
            if (rockets == 0 || !player.gliding().rocket(10 * (strength + 1) + rolls.nextInt(6) + rolls.nextInt(7))) return false;
            rockets--;
            lit++;
            return true;
        }
    }

    private static final Ground FLAT = (x, z) -> 64;

    @Test
    void aFlightLandsWithinTwoBlocksWhicheverWayAndHoweverFarItGoes() {
        for (int[] to : new int[][] {{150, 0}, {-200, 40}, {30, 260}, {0, -500}, {500, 0}, {353, 353}, {-700, 700}, {1000, 0}}) {
            Rig rig = new Rig(FLAT).to(to[0], to[1]).run(4000);
            rig.lands();
            assertEquals("done", rig.motor.status().get("state"), rig.told());
            assertTrue(rig.off(to[0], to[1]) <= 2, rig.told());
        }
    }

    @Test
    void aMountainInTheWayIsFlownOver() {
        for (int high : new int[] {30, 60, 110}) {
            Ground mountain = (x, z) -> 64 + (int) Math.max(0, high - Math.abs(x - 250) * .9);
            Rig rig = new Rig(mountain).to(500, 0).run(4000);
            rig.lands();
            assertEquals("done", rig.motor.status().get("state"), rig.told());
            assertTrue(rig.off(500, 0) <= 2, rig.told());
        }
    }

    @Test
    void rocketsOfMorePowderCarryItAsSafely() {
        Ground mountain = (x, z) -> 64 + (int) Math.max(0, 60 - Math.abs(x - 250) * .9);
        for (int strength : new int[] {2, 3}) for (Ground ground : List.of(FLAT, mountain)) for (int far : new int[] {150, 500, 1000}) {
            Rig rig = new Rig(ground);
            rig.strength = strength;
            rig.to(far == 150 && ground == mountain ? 420 : far, 0).run(4000);
            rig.lands();
            assertEquals("done", rig.motor.status().get("state"), rig.told());
        }
    }

    @Test
    void aCliffRisingOutOfTheGroundIsFlownOver() {
        Ground cliff = (x, z) -> x > 200 && x < 320 ? 124 : 64;
        Rig rig = new Rig(cliff).to(450, 0).run(4000);
        rig.lands();
        assertEquals("done", rig.motor.status().get("state"), rig.told());
        assertTrue(rig.off(450, 0) <= 2, rig.told());
    }

    @Test
    void roughCountryIsFlownOverAndLandedOnWithoutAScratch() {
        for (int seed = 0; seed < 12; seed++) {
            double a = seed * .7, b = seed * 1.3;
            Ground hills = (x, z) -> 80 + (int) Math.round(14 * Math.sin(x / 31.0 + a) * Math.cos(z / 27.0 + b) + 6 * Math.sin(x / 11.0 + b) + 18 * Math.sin((x + z) / 90.0 + a));
            Rig rig = new Rig(hills).to(600, -350).run(5000);
            rig.lands();
            assertEquals("done", rig.motor.status().get("state"), rig.told());
            assertTrue(rig.lit <= 7, rig.told());
            String at = (String) rig.motor.status().get("landing");
            String[] site = at.split(",");
            assertTrue(rig.off(Integer.parseInt(site[0]), Integer.parseInt(site[2])) <= 2.5, rig.told());
            assertTrue(rig.off(600, -350) <= 27, rig.told());
        }
    }

    @Test
    void aStopInMidAirAnswersAtOnceAndLandsFirst() {
        for (int at : new int[] {8, 20, 40, 90, 150, 300, 335}) {
            Rig rig = new Rig(FLAT).to(500, 0).run(at);
            assertFalse(rig.player.onGround(), rig.told());
            rig.motor.stop("job_cancelled");
            assertFalse(rig.motor.active());
            assertEquals("job_cancelled", rig.motor.status().get("reason"));
            assertEquals(GlideMotor.COMMITTED, rig.motor.status().get("detail"));
            assertTrue(rig.motor.driving());
            rig.run(1500);
            rig.lands();
            assertEquals("", rig.motor.status().get("detail"), rig.told());
            assertEquals("job_cancelled", rig.motor.status().get("reason"));
        }
    }

    @Test
    void aStopBeforeTheJumpTakesTheWingsOffAndStays() {
        Rig rig = new Rig(FLAT).to(500, 0).run(2);
        rig.motor.stop("job_cancelled");
        rig.run(20);
        rig.lands();
        assertEquals(0, rig.lit);
        assertTrue(Math.hypot(rig.player.x() - .5, rig.player.z() - .5) < .1, rig.told());
    }

    @Test
    void withTheRocketsSpentItComesDownOnTheWayAndSaysSo() {
        Rig rig = new Rig(FLAT).to(1500, 0);
        rig.rockets = 1;
        rig.run(4000).lands();
        assertEquals("needs_replan", rig.motor.status().get("state"));
        assertEquals("flight_out_of_rockets", rig.motor.status().get("reason"));
        assertTrue(rig.player.x() > 200, rig.told());
    }

    @Test
    void overTheSeaItComesDownInTheWaterWhenThereIsNothingElse() {
        Rig rig = new Rig((x, z) -> x < 20 || x > 2000 ? 64 : 63);
        rig.sea = 63;
        rig.rockets = 1;
        rig.to(2100, 0).run(4000);
        assertTrue(rig.player.inWater(), rig.told());
        assertEquals(0, rig.player.hurt());
        assertEquals("flight_out_of_rockets", rig.motor.status().get("reason"));
    }

    @Test
    void aGoalInTheSeaIsLandedByOnTheNearestShore() {
        Rig rig = new Rig((x, z) -> x < 480 ? 64 : 63);
        rig.sea = 63;
        rig.to(495, 0).run(4000).lands();
        assertEquals("done", rig.motor.status().get("state"), rig.told());
        assertTrue(rig.player.x() < 480 && rig.player.x() > 474, rig.told());
    }

    @Test
    void withNoLandingNearTheGoalItSaysSoAndComesDownWhereItCan() {
        Rig rig = new Rig((x, z) -> x < 300 ? 64 : 64 + (Math.floorMod(x, 2) + Math.floorMod(z, 2)) * 2).to(500, 0).run(5000);
        assertFalse(rig.motor.driving());
        assertEquals("no_landing", rig.motor.status().get("reason"), rig.told());
    }

    @Test
    void groundThatNeverLoadsIsNotFlownInto() {
        Rig rig = new Rig((x, z) -> x > 300 ? Skyline.UNKNOWN : 64);
        rig.motor = new GlideMotor("f", new RouteMotor.Point(600, 64, 0), 1000);
        rig.run(5000);
        rig.lands();
        assertEquals("flight_unloaded", rig.motor.status().get("reason"), rig.told());
        assertTrue(rig.player.x() < 300, rig.told());
    }

    @Test
    void itDoesNotSetOutWithoutWingsRocketsSkyOrGround() {
        Rig bare = new Rig(FLAT).to(500, 0);
        bare.wings = false;
        bare.run(100);
        assertEquals("flight_no_elytra", bare.motor.status().get("reason"));

        Rig empty = new Rig(FLAT).to(500, 0);
        empty.rockets = 0;
        empty.run(100);
        assertEquals("flight_no_rocket", empty.motor.status().get("reason"));

        Rig shut = new Rig((x, z) -> Math.abs(x) + Math.abs(z) > 0 ? 200 : 64).to(500, 0);
        shut.run(100);
        assertEquals("flight_no_sky", shut.motor.status().get("reason"));
        for (Rig rig : List.of(bare, empty, shut)) {
            assertFalse(rig.motor.driving());
            assertEquals(0, rig.lit);
            assertTrue(rig.player.onGround());
        }

        var motor = new GlideMotor("f", new RouteMotor.Point(500, 64, 0), 1000);
        motor.tick(new GlideMotor.Body(.5, 90, .5, 0, -.5, 0, 0, 0, false, false, false), bare::top, bare::cell, bare);
        assertEquals("flight_ground", motor.status().get("reason"));
    }

    @Test
    void aFlightThatIsNotDownInTimeLandsWhereItIsAndSaysSo() {
        Rig rig = new Rig(FLAT).to(200_000, 0);
        rig.rockets = 200;
        rig.run(GlideMotor.LAND_TICKS + 1500);
        rig.lands();
        assertEquals("no_landing", rig.motor.status().get("reason"), rig.told());
    }
}
