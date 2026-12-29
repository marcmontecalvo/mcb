package com.vulpine.mcb.core.sim.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/** The numbers are the 26.4.1 game's: LivingEntity.travelInLava, jumpInLiquid, FlowingFluid and Entity's lava push. */
class LavaPhysicsTest {
    private static final double TOLERANCE = 1e-9;
    private static final double GRAVITY = .08, KEYS = .98;

    private final MemoryWorld world = new MemoryWorld();
    private final PhysicsWorld terrain = new PhysicsWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());

    private void fill(int x0, int y0, int z0, int x1, int y1, int z1, String block) {
        world.fill(new Box(new Cell(x0, y0, z0), new Cell(x1, y1, z1)), block);
    }

    /** A stone floor at y 63 under lava {@code deep} cells high. */
    private PlayerPhysics pool(int deep, double y) {
        fill(-6, 63, -6, 8, 63, 6, "minecraft:stone");
        fill(-6, 64, -6, 8, 63 + deep, 6, "minecraft:lava");
        var player = new PlayerPhysics(terrain, .5, y, .5);
        player.yaw(-90);
        return player;
    }

    @Test
    void aBodySinksSlowlyTowardTwiceAQuarterOfGravity() {
        var player = pool(8, 68);
        player.tick(Controls.STOP);
        assertEquals(-GRAVITY / 4, player.vy(), TOLERANCE);
        player.tick(Controls.STOP);
        assertEquals(68 - GRAVITY / 4, player.y(), TOLERANCE);
        assertEquals(-GRAVITY / 4 * 1.5, player.vy(), TOLERANCE);
    }

    @Test
    void theKeysPushSlowlyAndHalfOfTheSpeedCarries() {
        var player = pool(8, 68);
        player.tick(Controls.STOP.withForward(1));
        assertEquals(.5 + .02 * KEYS, player.x(), TOLERANCE);
        assertEquals(.02 * KEYS * .5, player.vx(), TOLERANCE);
    }

    @Test
    void holdingJumpRisesInDeepLava() {
        var player = pool(8, 66);
        player.tick(Controls.STOP.withJump(true));
        assertEquals(66 + (double) .04f, player.y(), TOLERANCE); // jumpInLiquid adds 0.04F
        assertEquals(0, player.vy(), TOLERANCE);
        player.tick(Controls.STOP.withJump(true));
        assertEquals(66 + 2 * (double) .04f, player.y(), TOLERANCE);
    }

    @Test
    void shallowLavaKeepsMoreOfTheFallThanDeepLava() {
        fill(-6, 63, -6, 8, 63, 6, "minecraft:stone");
        fill(-6, 64, -6, 8, 64, 6, "minecraft:lava[level=6]");
        var player = new PlayerPhysics(terrain, .5, 64.1, .5);
        player.velocity(0, -.05, 0);
        player.tick(Controls.STOP);
        assertEquals(-.05 * .8f - GRAVITY / 16 - GRAVITY / 4, player.vy(), TOLERANCE);
    }

    @Test
    void lavaHalvesTheFallBeingCarried() {
        var player = pool(8, 68);
        player.fallDistance(10);
        player.tick(Controls.STOP);
        assertEquals(5, player.fallDistance(), TOLERANCE);
        player.tick(Controls.STOP);
        assertEquals((5 + GRAVITY / 4) / 2, player.fallDistance(), TOLERANCE, "the tick's own drop is halved with the rest");
    }

    @Test
    void aBodyAgainstABankHopsOutOnlyWhileItHoldsJump() {
        for (boolean jump : new boolean[] {true, false}) {
            var player = pool(2, 65.45);
            fill(1, 64, -6, 8, 65, 6, "minecraft:stone");
            player.velocity(.3, 0, 0);
            player.tick(Controls.STOP.withForward(1).withJump(jump));
            if (jump) assertEquals(.3f, player.vy(), TOLERANCE);
            else assertTrue(player.vy() < 0, "sinks along the bank, vy " + player.vy());
        }
    }

    @Test
    void waterOverLavaPushesWithBothCurrents() {
        // both flow the same way, so together they push harder than the water alone
        double[] pushed = new double[2];
        for (int i = 0; i < 2; i++) {
            fill(-6, 63, -6, 8, 63, 6, "minecraft:stone");
            fill(0, 64, 0, 0, 64, 0, i == 0 ? "minecraft:stone" : "minecraft:lava[level=2]");
            fill(1, 64, 0, 1, 64, 0, i == 0 ? "minecraft:stone" : "minecraft:lava[level=4]");
            fill(0, 65, 0, 0, 65, 0, "minecraft:water[level=2]");
            fill(1, 65, 0, 1, 65, 0, "minecraft:water[level=4]");
            var player = new PlayerPhysics(terrain, .5, i == 0 ? 65 : 64.5, .5);
            player.velocity(.1, 0, 0);
            player.tick(Controls.STOP);
            pushed[i] = player.moved()[0];
        }
        assertTrue(pushed[1] > pushed[0], pushed[1] + " against " + pushed[0]);
    }

    @Test
    void flowingLavaPushesDownhill() {
        fill(-6, 63, -6, 8, 63, 6, "minecraft:stone");
        fill(0, 64, 0, 0, 64, 0, "minecraft:lava[level=2]");
        fill(1, 64, 0, 1, 64, 0, "minecraft:lava[level=4]");
        var player = new PlayerPhysics(terrain, .5, 64, .5);
        player.tick(Controls.STOP);
        player.tick(Controls.STOP);
        assertTrue(player.x() > .5, "pushed toward the lower level, x " + player.x());
    }
}
