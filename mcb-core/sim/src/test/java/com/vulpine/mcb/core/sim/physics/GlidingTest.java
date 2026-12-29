package com.vulpine.mcb.core.sim.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/**
 * Elytra flight, firework rockets and Riptide, with the numbers of the 26.3 game code ({@code LivingEntity.updateFallFlyingMovement},
 * {@code FireworkRocketEntity.tick}, {@code TridentItem.releaseUsing}). Yaw -90 looks along +x.
 */
class GlidingTest {
    private static final float DRAG_H = .99f, DRAG_V = .98f;
    private final MemoryWorld world = new MemoryWorld();
    private final PhysicsWorld terrain = new PhysicsWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());
    private final PlayerPhysics player = new PlayerPhysics(terrain, .5, 200, .5);
    private final Gliding gliding = player.gliding();

    GlidingTest() {
        player.yaw(-90);
    }

    private void run(int ticks, Controls controls) {
        for (int i = 0; i < ticks; i++) player.tick(controls);
    }

    /** In the air with an elytra on, one tick with the jump key down starts the flight. */
    private void takeOff() {
        gliding.equipElytra(true);
        run(1, Controls.STOP.withJump(true));
        assertTrue(gliding.flying());
    }

    // --- the look vector (Entity.calculateViewVector through Mth's sine table)

    @Test
    void theSineTableIsSymmetricAndExactAtTheQuarterTurns() {
        assertEquals(1, Gliding.sin(Math.PI / 2));
        assertEquals(0, Gliding.sin(Math.PI));
        assertEquals(0, Gliding.cos(Math.PI / 2));
        assertEquals(-1, Gliding.cos(Math.PI));
        for (double angle = .01; angle < 7; angle += .37) {
            assertEquals(-Gliding.sin(angle), Gliding.sin(-angle));
            assertEquals(Gliding.cos(angle), Gliding.cos(-angle));
            assertEquals(Math.sin(angle), Gliding.sin(angle), 5e-5);
        }
    }

    @Test
    void theLookVectorFollowsYawAndPitch() {
        double[] south = Gliding.look(0, 0);
        assertEquals(0, south[0], 1e-6);
        assertEquals(0, south[1], 1e-6);
        assertEquals(1, south[2], 1e-6);
        assertEquals(1, Gliding.look(-90, 0)[0], 1e-6);
        assertEquals(-1, Gliding.look(0, 90)[1], 1e-6);
        assertEquals(1, Gliding.look(0, -90)[1], 1e-6);
    }

    // --- starting and ending a flight

    @Test
    void aJumpInTheAirStartsAFlightOnlyWithAnElytraOn() {
        run(1, Controls.STOP.withJump(true));
        assertFalse(gliding.flying(), "no elytra");
        gliding.equipElytra(true);
        run(1, Controls.STOP);
        run(1, Controls.STOP.withJump(true));
        assertTrue(gliding.flying());
        assertEquals("FALL_FLYING", player.pose());
    }

    @Test
    void aJumpOnTheGroundDoesNotStartAFlight() {
        world.fill(new Box(new Cell(-2, 199, -2), new Cell(2, 199, 2)), "minecraft:stone");
        run(2, Controls.STOP);
        gliding.equipElytra(true);
        run(1, Controls.STOP.withJump(true));
        assertFalse(gliding.flying());
    }

    @Test
    void aKeyHeldDownDoesNotRestartAFlightThatEnded() {
        takeOff();
        gliding.stop();
        run(1, Controls.STOP.withJump(true));
        assertFalse(gliding.flying(), "the key was already down");
        run(1, Controls.STOP);
        run(1, Controls.STOP.withJump(true));
        assertTrue(gliding.flying(), "a fresh press starts it");
    }

    @Test
    void landingEndsTheFlight() {
        world.fill(new Box(new Cell(-40, 63, -3), new Cell(40, 63, 3)), "minecraft:stone");
        player.place(.5, 70, .5);
        takeOff();
        for (int i = 0; i < 200 && !player.onGround(); i++) run(1, Controls.STOP);
        assertTrue(player.onGround());
        run(1, Controls.STOP);
        assertFalse(gliding.flying());
        assertEquals("STANDING", player.pose());
    }

    @Test
    void aGentleGlideLandsWithoutFallDamageHoweverFarItDropped() {
        world.fill(new Box(new Cell(-4000, 63, -3), new Cell(4000, 63, 3)), "minecraft:stone");
        player.place(.5, 150, .5);
        takeOff();
        for (int i = 0; i < 4000 && !player.onGround(); i++) run(1, Controls.STOP);
        assertTrue(player.onGround());
        assertEquals(0, player.takeDamage(), "the fall counts at most one block while it glides slowly");
    }

    @Test
    void aDiveLandsHardBecauseTheFallCountsInFull() {
        world.fill(new Box(new Cell(-3, 63, -3), new Cell(3, 63, 3)), "minecraft:stone");
        player.place(.5, 130, .5);
        player.pitch(90);
        takeOff();
        for (int i = 0; i < 400 && !player.onGround(); i++) run(1, Controls.STOP);
        assertTrue(player.onGround());
        assertTrue(player.takeDamage() > 0);
    }

    // --- the flight itself (updateFallFlyingMovement)

    @Test
    void theFirstTickOfLevelFlightFromRestIsTheGameNumbers() {
        gliding.equipElytra(true);
        player.velocity(0, 0, 0);
        run(1, Controls.STOP.withJump(true));
        // movement.y = 0.08 * (-1 + 0.75) = -0.02; the lift f = -(-0.02) * 0.1 * 1 = 0.002 goes along the look and up
        // moveH is taken on entry (0), so the turn step pulls the lift's x back a tenth: .002 * .9
        assertEquals(.002 * .9 * DRAG_H, player.vx(), 1e-12);
        assertEquals((-.02 + .002) * DRAG_V, player.vy(), 1e-12);
        assertEquals(0, player.vz(), 1e-12);
    }

    @Test
    void speedIsTurnedTowardTheLookAtTenPercentATick() {
        takeOff();
        player.velocity(0, 0, 1);       // moving south, looking east (+x)
        run(1, Controls.STOP);
        // movement (0,-.02,1): lift .002 east; then each axis moves a tenth of the way to look/lookH * moveH, moveH = 1 (taken on entry)
        double x = (.002 + (1 - .002) * .1) * DRAG_H;
        assertEquals(x, player.vx(), 1e-9);
        assertEquals(DRAG_H * .9, player.vz(), 1e-9);
    }

    @Test
    void aClimbExchangesSpeedForHeight() {
        player.pitch(-40);
        takeOff();
        player.velocity(1, 0, 0);
        double before = Math.hypot(player.vx(), player.vz());
        run(1, Controls.STOP);
        assertTrue(player.vy() > 0, "a nose-up glide rises on speed");
        assertTrue(Math.hypot(player.vx(), player.vz()) < before, "and gives some of it up");
    }

    @Test
    void aSteepDiveGainsSpeed() {
        player.pitch(60);
        takeOff();
        player.velocity(.5, 0, 0);
        for (int i = 0; i < 20; i++) run(1, Controls.STOP);
        assertTrue(Math.hypot(player.vx(), player.vz()) > .5 || player.vy() < -.5);
        assertTrue(player.vy() < 0);
    }

    // --- a wall (LivingEntity.handleFallFlyingCollisions)

    @Test
    void aWallAtSpeedHurtsByTenTimesTheLostSpeedMinusThree() {
        world.fill(new Box(new Cell(1, 190, -3), new Cell(1, 215, 3)), "minecraft:stone");
        takeOff();
        player.velocity(1, 0, 0);
        run(1, Controls.STOP);
        assertEquals(7.0, player.takeDamage(), 1e-6);
    }

    @Test
    void aGentleBumpIntoAWallCostsNothing() {
        world.fill(new Box(new Cell(1, 190, -3), new Cell(1, 215, 3)), "minecraft:stone");
        takeOff();
        player.velocity(.25, 0, 0);
        run(1, Controls.STOP);
        assertEquals(0, player.takeDamage());
    }

    // --- firework rockets (FireworkRocketEntity.tick)

    @Test
    void aRocketLastsTenTicksPerFlightLevelPlusTheRolls() {
        assertEquals(10 * (1 + 1) + 3 + 4, Gliding.rocketLifetime(1, 3, 4));
        assertEquals(10 * (3 + 1), Gliding.rocketLifetime(3, 0, 0));
    }

    @Test
    void aRocketPullsTheBodyAlongTheLookEveryTickOfItsLife() {
        takeOff();
        player.velocity(0, 0, 0);
        gliding.rocket(Gliding.rocketLifetime(1, 0, 0));
        double fromX = player.x();
        run(1, Controls.STOP);
        // The rocket is its own entity and ticks after its rider: the body moves by the flight alone,
        // then carries delta += look * .1 + (look * 1.5 - delta) * .5 into the next tick.
        double flight = (.002 - .002 * .1) * DRAG_H;
        assertEquals(flight, player.x() - fromX, 1e-9);
        assertEquals(flight + .1 + (1.5 - flight) * .5, player.vx(), 1e-9);
        double fall = (-.02 + .002) * DRAG_V;
        assertEquals(fall - fall * .5, player.vy(), 1e-9);
    }

    @Test
    void everyRocketFiredPullsOnItsOwn() {
        takeOff();
        player.velocity(0, 0, 0);
        gliding.rocket(5);
        gliding.rocket(9);
        run(1, Controls.STOP);
        double once = (.002 - .002 * .1) * DRAG_H;
        once += .1 + (1.5 - once) * .5;
        assertEquals(once + .1 + (1.5 - once) * .5, player.vx(), 1e-9);
        assertEquals(9, gliding.rocketTicks(), "the longest-lived one");
    }

    @Test
    void aRocketBurnsOutAfterItsLifetimeAndOnlyThen() {
        takeOff();
        gliding.rocket(5);
        int boosted = 0;
        for (int i = 0; i < 12; i++) {
            if (gliding.rocketTicks() > 0) boosted++;
            run(1, Controls.STOP);
        }
        assertEquals(0, gliding.rocketTicks());
        assertEquals(6, boosted, "the game pushes, counts, and only then asks whether life passed the lifetime");
    }

    @Test
    void aRocketNeedsAFlightToCarryIt() {
        gliding.equipElytra(true);
        assertFalse(gliding.rocket(20));
        assertEquals(0, gliding.rocketTicks());
    }

    // --- Riptide (TridentItem.releaseUsing)

    private void water(int y0, int y1) {
        world.fill(new Box(new Cell(-8, y0, -3), new Cell(40, y1, 3)), "minecraft:water");
    }

    @Test
    void riptideThrowsTheBodyAlongTheLookByTheLevelsStrength() {
        water(190, 215);
        player.place(.5, 200, .5);
        run(1, Controls.STOP);
        assertTrue(gliding.riptide(1));
        assertEquals(1.5, player.vx(), 1e-9);
        assertTrue(gliding.spinning());
        assertEquals("SPIN_ATTACK", player.pose());
    }

    @Test
    void riptideStrengthGrowsWithTheEnchantmentLevel() {
        water(190, 215);
        for (int level = 1; level <= 3; level++) {
            player.place(.5, 200, .5);
            run(1, Controls.STOP);
            player.velocity(0, 0, 0);
            gliding.riptide(level);
            assertEquals(3.0 * (1 + level) / 4, player.vx(), 1e-9, "level " + level);
        }
    }

    @Test
    void riptideFollowsThePitchToo() {
        water(190, 215);
        player.place(.5, 200, .5);
        player.pitch(-90);
        run(1, Controls.STOP);
        player.velocity(0, 0, 0);
        gliding.riptide(2);
        assertEquals(2.25, player.vy(), 1e-6);
        assertEquals(0, player.vx(), 1e-6);
    }

    @Test
    void riptideNeedsWaterAndAnEnchantment() {
        player.place(.5, 200, .5);
        run(1, Controls.STOP);
        assertFalse(gliding.riptide(1), "dry air");
        water(190, 215);
        player.place(.5, 200, .5);
        run(1, Controls.STOP);
        assertFalse(gliding.riptide(0), "no enchantment");
        assertEquals(0, player.vx(), 1e-12);
        assertFalse(gliding.spinning());
    }

    @Test
    void riptideLiftsABodyOffTheFloorFirst() {
        world.fill(new Box(new Cell(-8, 199, -3), new Cell(40, 199, 3)), "minecraft:stone");
        water(200, 215);
        player.place(.5, 200, .5);
        run(2, Controls.STOP);
        assertTrue(player.onGround());
        gliding.riptide(1);
        assertFalse(player.onGround());
        assertEquals(200 + 1.1999999284744263, player.y(), 1e-9);
    }

    @Test
    void theSpinLastsTwentyTicksAndAWallEndsItAtOnce() {
        water(190, 215);
        player.place(.5, 200, .5);
        run(1, Controls.STOP);
        gliding.riptide(1);
        run(19, Controls.STOP);
        assertTrue(gliding.spinning());
        run(1, Controls.STOP);
        assertFalse(gliding.spinning());

        world.fill(new Box(new Cell(2, 190, -3), new Cell(2, 215, 3)), "minecraft:stone");
        player.place(.5, 200, .5);
        run(1, Controls.STOP);
        gliding.riptide(3);
        run(3, Controls.STOP);
        assertFalse(gliding.spinning(), "it hit the wall");
    }

    /** The game looks for the wall after the move, so the tick that hits it already shows no spin (live recordings). */
    @Test
    void theTickThatThrowsTheBodyIntoAWallShowsNoSpin() {
        water(190, 215);
        world.fill(new Box(new Cell(1, 190, -3), new Cell(1, 215, 3)), "minecraft:stone");
        player.place(.5, 200, .5);
        run(1, Controls.STOP);
        gliding.riptide(3);
        run(1, Controls.STOP);
        assertTrue(player.horizontalCollision());
        assertFalse(gliding.spinning());
        assertEquals("STANDING", player.pose());
    }

    @Test
    void aFlightPausesInWaterAndMovesByTheSwimRules() {
        takeOff();
        water(190, 215);
        player.place(.5, 200, .5);
        run(1, Controls.STOP);
        assertTrue(player.inWater());
        assertFalse(gliding.active());
    }
}
