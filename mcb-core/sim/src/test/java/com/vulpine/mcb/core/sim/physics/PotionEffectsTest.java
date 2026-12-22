package com.vulpine.mcb.core.sim.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** Numbers are Minecraft 26.3's (MobEffects modifiers, LivingEntity.travelInAir / travelInWater). */
class PotionEffectsTest {
    private static final double GRAVITY = .08, DRAG = .98f, WALK = .1, SPRINT = .13;
    private final MemoryWorld world = new MemoryWorld();
    private final PhysicsWorld terrain = new PhysicsWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());
    private final PlayerPhysics player = new PlayerPhysics(terrain, .5, 64, .5);
    private final PotionEffects potions = player.potions();

    PotionEffectsTest() {
        player.yaw(-90);
    }

    private void run(int ticks, Controls controls) {
        for (int i = 0; i < ticks; i++) player.tick(controls);
    }

    private void floor() {
        world.fill(new Box(new Cell(-2, 63, -3), new Cell(60, 63, 3)), "minecraft:stone");
        run(2, Controls.STOP);
    }

    @Test
    void speedAndSlownessScaleTheWalkMultiplicatively() {
        assertEquals(1, potions.speedFactor(), 1e-12);
        potions.speed(0);
        assertEquals(1 + (double) .2f, potions.speedFactor(), 1e-12);
        potions.speed(1);
        assertEquals(1 + (double) .2f * 2, potions.speedFactor(), 1e-12);
        potions.slowness(0);
        assertEquals((1 + (double) .2f * 2) * (1 - (double) .15f), potions.speedFactor(), 1e-12);
        potions.speed(-1);
        assertEquals(1 - (double) .15f, potions.speedFactor(), 1e-12);
        potions.slowness(2);
        assertEquals(1 - (double) .15f * 3, potions.speedFactor(), 1e-12);
    }

    @Test
    void slownessSevenAndUpStandsStill() {
        potions.slowness(6);
        assertEquals(0, potions.speedFactor(), 0);
        potions.slowness(9);
        assertEquals(0, potions.speedFactor(), 0);
    }

    @Test
    void clearingEveryEffectRestoresPlainMotion() {
        potions.speed(3);
        potions.slowness(1);
        potions.jumpBoost(2);
        potions.slowFalling(true);
        potions.levitation(1);
        potions.depthStrider(3);
        potions.dolphinsGrace(true);
        potions.clear();
        assertEquals(1, potions.speedFactor(), 0);
        assertEquals(.42f, potions.jump(.42f), 0);
        assertEquals(-.5, potions.gravity(-.4, -.5), 0);
        assertEquals(.8, potions.waterDrag(.8), 0);
        assertEquals(.02, potions.swimSpeed(.02), 0);
    }

    @Test
    void jumpBoostAddsATenthPerLevelAfterTheBlockFactor() {
        assertEquals(.42f, potions.jump(.42f), 0);
        potions.jumpBoost(0);
        assertEquals(.42f + .1f, potions.jump(.42f), 0);
        potions.jumpBoost(2);
        assertEquals(.42f + .1f * 3, potions.jump(.42f), 0);
        // the block factor scales the base only: honey's .5 gives .21 + .3
        assertEquals(.42f * .5f + .1f * 3, potions.jump(.42f * .5f), 0);
    }

    @Test
    void slowFallingCapsGravityOnlyWhileNotRising() {
        potions.slowFalling(true);
        assertEquals((-.3 - .01) * DRAG, potions.gravity(-.3, (-.3 - GRAVITY) * DRAG), 1e-12);
        assertEquals(-.01 * DRAG, potions.gravity(0, -GRAVITY * DRAG), 1e-12);
        assertEquals((.3 - GRAVITY) * DRAG, potions.gravity(.3, (.3 - GRAVITY) * DRAG), 1e-12);
    }

    @Test
    void levitationPullsTheSpeedTowardFiveHundredthsPerLevel() {
        potions.levitation(0);
        assertEquals((-.2 + (.05 - -.2) * .2) * DRAG, potions.gravity(-.2, (-.2 - GRAVITY) * DRAG), 1e-12);
        potions.levitation(2);
        assertEquals((.1 + (.15 - .1) * .2) * DRAG, potions.gravity(.1, (.1 - GRAVITY) * DRAG), 1e-12);
        potions.slowFalling(true);
        assertEquals((.1 + (.15 - .1) * .2) * DRAG, potions.gravity(.1, 0), 1e-12, "levitation wins over slow falling");
    }

    /** LivingEntity.aiStep ends the fall before travel, so the fall left after a tick is that tick's own drop. */
    @Test
    void slowFallingLeavesEachTicksOwnDropAsTheFallDistance() {
        potions.slowFalling(true);
        run(20, Controls.STOP);
        double before = player.box().minY();
        run(1, Controls.STOP);
        assertEquals((float) (before - player.box().minY()), player.fallDistance(), 0);
        assertTrue(player.fallDistance() > 0, "still falling");
    }

    @Test
    void depthStriderBlendsTheWaterDragTowardTheLandWalkDragAndHalvesAirborne() {
        potions.depthStrider(3);
        double blended = .8 + (.54600006f - .8) * 1;
        assertEquals(blended, potions.waterDrag(.8, 1), 1e-7);
        assertEquals(.8 + (.54600006f - .8) * .5, potions.waterDrag(.8, .5), 1e-7);
        potions.depthStrider(1);
        assertEquals(.8 + (.54600006f - .8) * (1 / 3.0), potions.waterDrag(.8, 1), 1e-6);
        assertEquals(.9 + (.54600006f - .9) * (1 / 3.0), potions.waterDrag(.9, 1), 1e-6);
    }

    @Test
    void dolphinsGraceFixesTheDragAtNinetySixHundredths() {
        potions.dolphinsGrace(true);
        assertEquals(.96, potions.waterDrag(.8, 1), 1e-6);
        potions.depthStrider(3);
        assertEquals(.96, potions.waterDrag(.9, .5), 1e-6);
    }

    @Test
    void depthStriderBlendsTheSwimAccelerationTowardTheWalkSpeed() {
        potions.depthStrider(3);
        assertEquals(.02 + (WALK - .02) * 1, potions.swimSpeed(.02, 1, WALK), 1e-7);
        assertEquals(.02 + (SPRINT - .02) * .5, potions.swimSpeed(.02, .5, SPRINT), 1e-7);
        potions.speed(0);
        assertEquals(.02 + (SPRINT * 1.2 - .02) * 1, potions.swimSpeed(.02, 1, SPRINT), 1e-7);
        potions.depthStrider(0);
        assertEquals(.02, potions.swimSpeed(.02, 1, SPRINT), 1e-12);
    }

    // ---- through the body ----

    @Test
    void aSpeedPotionWalksFartherInTheSameTicks() {
        floor();
        Controls forward = Controls.STOP.withForward(1);
        run(30, forward);
        double plain = player.x() - .5;
        player.place(.5, 64, .5);
        run(2, Controls.STOP);
        potions.speed(1);
        run(30, forward);
        assertEquals(plain * 1.4, player.x() - .5, plain * .05);
    }

    @Test
    void jumpBoostRaisesThePeakByTheSumOfTheTallerRise() {
        floor();
        player.tick(Controls.STOP.withJump(true));
        double top = player.y();
        for (int i = 0; i < 40; i++) {
            player.tick(Controls.STOP);
            top = Math.max(top, player.y());
        }
        assertEquals(64 + PlayerPhysics.riseOf(.42), top, .01);
        run(40, Controls.STOP);
        potions.jumpBoost(1);
        player.tick(Controls.STOP.withJump(true));
        top = player.y();
        for (int i = 0; i < 40; i++) {
            player.tick(Controls.STOP);
            top = Math.max(top, player.y());
        }
        assertEquals(64 + PlayerPhysics.riseOf(.62), top, .01);
    }

    @Test
    void slowFallingSinksAtAFortyNinthOfABlockATickAndLandsUnhurt() {
        floor();
        player.place(.5, 164, .5);
        potions.slowFalling(true);
        run(400, Controls.STOP);
        assertTrue(player.onGround());
        assertEquals(0, player.fallTaken(), 1e-12);
    }

    @Test
    void levitationCarriesTheBodyUpAtFiveHundredthsASettledTick() {
        floor();
        potions.levitation(0);
        run(60, Controls.STOP);
        // fixed point of v' = (v + (.05 - v) * .2) * .98
        double fixed = .05 * .2 * DRAG / (1 - .8 * DRAG);
        assertEquals(fixed, player.vy(), 1e-3);
        assertTrue(player.y() > 66);
    }

    @Test
    void depthStriderAndDolphinsGraceCarryASwimmerFarther() {
        world.fill(new Box(new Cell(-2, 60, -3), new Cell(60, 66, 3)), "minecraft:water[level=0]");
        world.fill(new Box(new Cell(-2, 59, -3), new Cell(60, 59, 3)), "minecraft:stone");
        player.place(.5, 61, .5);
        Controls forward = Controls.STOP.withForward(1);
        run(25, forward);
        double plain = player.x() - .5;
        player.place(.5, 61, .5);
        run(40, Controls.STOP);
        potions.depthStrider(3);
        run(25, forward);
        double strider = player.x() - .5;
        player.place(.5, 61, .5);
        run(40, Controls.STOP);
        potions.depthStrider(0);
        potions.dolphinsGrace(true);
        run(25, forward);
        double grace = player.x() - .5;
        assertTrue(strider > plain * 1.5, strider + " vs " + plain);
        assertTrue(grace > plain * 1.5, grace + " vs " + plain);
    }
}
