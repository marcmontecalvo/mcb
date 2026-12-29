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

    /** One flier over made-up ground that is stone up to its surface, or water where {@link #sea} says so. */
    private static final boolean TRACE = Boolean.valueOf("true");

    static final class Rig implements GlideMotor.Hands {
        final Ground ground;
        final PlayerPhysics player;
        final Random rolls = new Random(5);
        int rockets = 20, lit, ticks, sea = Integer.MIN_VALUE;
        boolean wings = true;
        /** The ground farther from the body than this is not loaded. */
        double loaded = 160;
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
            return top <= sea ? "minecraft:water[level=0]" : "minecraft:stone";
        }

        int top(int x, int z) {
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
            motor = new GlideMotor("f", new RouteMotor.Point(x, ground.top(x, z), z));
            return this;
        }

        void tick() {
            var p = player;
            var in = motor.tick(new GlideMotor.Body(p.x(), p.y(), p.z(), p.vx(), p.vy(), p.vz(), p.yaw(), pitch, p.onGround(), p.inWater(),
                    p.gliding().flying()), this::top, this::cell, this);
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
            if (rockets == 0 || !player.gliding().rocket(20 + rolls.nextInt(6) + rolls.nextInt(7))) return false;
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
            System.out.printf("flight %d,%d: off %.2f %s%n", to[0], to[1], rig.off(to[0], to[1]), rig.told());
            rig.lands();
            assertEquals("done", rig.motor.status().get("state"), rig.told());
            assertTrue(rig.off(to[0], to[1]) <= 2, rig.told());
        }
    }
}
