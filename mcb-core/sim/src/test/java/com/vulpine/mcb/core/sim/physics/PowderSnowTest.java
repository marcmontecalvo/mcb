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
 * Numbers are Minecraft 26.3's: PowderSnowBlock.entityInside (stuck multiplier 0.9, 1.5, 0.9), getCollisionShape
 * (leather boots stand on it; a fall over 2.5 blocks sinks through its 0.9 high shape), LivingEntity.aiStep (freezing:
 * +1 a tick inside (+2 when the box reaches another snow cell), -2 outside, 1 damage every 40 ticks at 140) and handleRelativeFrictionAndCalculateMovement (a body in leather boots climbs powder snow).
 */
class PowderSnowTest {
    private static final String SNOW = "minecraft:powder_snow";
    private final MemoryWorld world = new MemoryWorld();
    private final PhysicsWorld terrain = new PhysicsWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());
    private PlayerPhysics player = new PlayerPhysics(terrain, .5, 62, .5);

    private void run(int ticks, Controls controls) {
        for (int i = 0; i < ticks; i++) player.tick(controls);
    }

    /** A stone floor at y 59 with a column of powder snow from y 60 up to {@code top}. */
    private void pit(int top) {
        world.fill(new Box(new Cell(-3, 59, -3), new Cell(3, 59, 3)), "minecraft:stone");
        world.fill(new Box(new Cell(-3, 60, -3), new Cell(3, top, 3)), SNOW);
    }

    /** A one block layer of powder snow at y 63 (top at 64) over stone, a body above it. */
    private void layer(double bodyY) {
        world.fill(new Box(new Cell(-3, 62, -3), new Cell(3, 62, 3)), "minecraft:stone");
        world.fill(new Box(new Cell(-3, 63, -3), new Cell(3, 63, 3)), SNOW);
        player = new PlayerPhysics(terrain, .5, bodyY, .5);
    }

    @Test
    void aBodyInPowderSnowSinksAtTheStuckRate() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 68, .5);
        run(6, Controls.STOP);
        double before = player.y();
        run(1, Controls.STOP);
        // (0 - gravity) * drag, then scaled by the 1.5 vertical stuck factor: the body creeps down
        assertEquals(-.08 * .98f * 1.5, player.y() - before, 1e-9);
    }

    @Test
    void powderSnowDoesNotCapTheFallSpeedLikeALadder() {
        pit(70);
        // 71.2 is the height from which the box meets the snow top at 71 with a speed past the ladder cap of 0.15
        player = new PlayerPhysics(terrain, .5, 71.2, .5);
        while (!player.powderSnow().inPowderSnow()) player.tick(Controls.STOP);
        double vy = player.vy();
        double before = player.y();
        assertTrue(vy < -.2, "past the ladder cap: " + vy);
        player.tick(Controls.STOP);
        assertEquals(1.5 * vy, player.y() - before, 1e-6);
    }

    @Test
    void aTickThatReachesAnotherSnowCellWhileInsideFreezesTwice() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 80, .5);
        while (!player.powderSnow().inPowderSnow()) player.tick(Controls.STOP);
        int cells = player.world().count("minecraft:powder_snow", player.x(), player.y(), player.z(), .3, 1.8);
        int frozen = player.powderSnow().ticksFrozen();
        int doubled = 0;
        for (int i = 0; i < 30; i++) {
            player.tick(Controls.STOP);
            int now = player.world().count("minecraft:powder_snow", player.x(), player.y(), player.z(), .3, 1.8);
            int step = player.powderSnow().ticksFrozen() - frozen;
            assertEquals(now > cells ? 2 : 1, step, "tick " + i + " cells " + cells + " -> " + now);
            if (step == 2) doubled++;
            cells = now;
            frozen = player.powderSnow().ticksFrozen();
        }
        assertTrue(doubled >= 1, "sinking into the pit reaches new cells");
    }

    @Test
    void walkingIsScaledByTheStuckFactorAndThenStops() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 60, .5);
        run(3, Controls.STOP);
        player.yaw(-90);
        player.tick(new Controls(1, 0, false, false, false));
        double firstStep = player.x();
        assertTrue(firstStep > .5);
        // the whole velocity is zeroed after a stuck move, so the next tick starts from rest
        assertEquals(0, player.vx(), 0);
    }

    @Test
    void landingInPowderSnowIsNotHurtAndTheFallIsForgiven() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 100, .5);
        run(30, Controls.STOP);
        while (!player.powderSnow().inPowderSnow()) player.tick(Controls.STOP);
        double before = player.y();
        player.tick(Controls.STOP);
        assertEquals(before - player.y(), player.fallDistance(), 1e-9, "only the tick's own drop is left");
        run(60, Controls.STOP);
        assertEquals(0, player.takeDamage(), 0);
        assertTrue(player.y() < 70);
    }

    @Test
    void leatherBootsStandOnTopOfPowderSnow() {
        layer(65.5);
        player.powderSnow().leatherBoots(true);
        run(40, Controls.STOP);
        assertEquals(64, player.y(), 1e-6);
        assertTrue(player.onGround());
        assertFalse(player.powderSnow().inPowderSnow());
    }

    @Test
    void withoutBootsTheSameLayerIsSunkInto() {
        layer(65.5);
        run(40, Controls.STOP);
        assertTrue(player.y() < 64, "sank into the layer, y=" + player.y());
    }

    @Test
    void sneakingBootsDescendThroughPowderSnow() {
        layer(65.5);
        player.powderSnow().leatherBoots(true);
        run(20, Controls.STOP);
        assertEquals(64, player.y(), 1e-6);
        run(20, new Controls(0, 0, false, false, true));
        assertTrue(player.y() < 64, "sank when sneaking, y=" + player.y());
    }

    @Test
    void aFallOverTwoAndAHalfBlocksSinksEvenInBoots() {
        layer(75);
        player.powderSnow().leatherBoots(true);
        run(60, Controls.STOP);
        assertTrue(player.y() < 64, "fell through, y=" + player.y());
        assertEquals(0, player.takeDamage(), 0);
    }

    @Test
    void jumpingInPowderSnowInLeatherBootsClimbs() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 62, .5);
        // sneaking sinks a booted body into the snow
        run(4, new Controls(0, 0, false, false, true));
        player.powderSnow().leatherBoots(true);
        double before = player.y();
        run(2, new Controls(0, 0, true, false, false));
        assertTrue(player.y() > before, "rose, dy=" + (player.y() - before));
    }

    @Test
    void jumpingInPowderSnowWithoutBootsJustSinks() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 62, .5);
        run(4, Controls.STOP);
        double before = player.y();
        player.tick(new Controls(0, 0, true, false, false));
        player.tick(new Controls(0, 0, true, false, false));
        double second = player.y() - before;
        assertTrue(second < 0, "a bare body does not climb powder snow, dy=" + second);
        run(1, new Controls(0, 0, true, false, false));
    }

    @Test
    void freezeTicksBuildOneATickInsideAndCapAt140() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 60, .5);
        var snow = player.powderSnow();
        run(10, Controls.STOP);
        assertEquals(10, snow.ticksFrozen());
        assertTrue(snow.inPowderSnow());
        run(200, Controls.STOP);
        assertEquals(140, snow.ticksFrozen());
        assertEquals(1, snow.percentFrozen(), 0);
        assertTrue(snow.fullyFrozen());
    }

    @Test
    void freezeTicksDecayByTwoOutside() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 60, .5);
        run(30, Controls.STOP);
        // lifted out: clear the column and the body is outside powder snow
        world.fill(new Box(new Cell(-3, 60, -3), new Cell(3, 70, 3)), "minecraft:air");
        run(1, Controls.STOP);
        assertEquals(28, player.powderSnow().ticksFrozen());
        run(20, Controls.STOP);
        assertEquals(0, player.powderSnow().ticksFrozen());
    }

    @Test
    void aFullyFrozenBodyTakesOneDamageEveryFortyTicks() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 60, .5);
        run(159, Controls.STOP);
        assertEquals(0, player.takeDamage(), 0);
        run(1, Controls.STOP);
        assertEquals(1, player.takeDamage(), 0);
        run(40, Controls.STOP);
        assertEquals(1, player.takeDamage(), 0);
    }

    @Test
    void anyLeatherArmourPieceStopsTheFreezing() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 60, .5);
        player.powderSnow().freezeImmune(true);
        run(200, Controls.STOP);
        assertEquals(0, player.powderSnow().ticksFrozen());
        assertEquals(0, player.takeDamage(), 0);
    }

    @Test
    void leatherBootsAreArmourToo() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 60, .5);
        player.powderSnow().leatherBoots(true);
        run(50, Controls.STOP);
        assertEquals(0, player.powderSnow().ticksFrozen());
    }

    @Test
    void freezingSlowsTheWalkByHalfAtFullFreeze() {
        pit(70);
        player = new PlayerPhysics(terrain, .5, 60, .5);
        var snow = player.powderSnow();
        assertEquals(0, snow.speedBonus(), 0);
        snow.ticksFrozen(70);
        assertEquals(-.025f, snow.speedBonus(), 0);
        snow.ticksFrozen(140);
        assertEquals(-.05f, snow.speedBonus(), 0);
        snow.ticksFrozen(500);
        assertEquals(-.05f, snow.speedBonus(), 0);
    }
}
