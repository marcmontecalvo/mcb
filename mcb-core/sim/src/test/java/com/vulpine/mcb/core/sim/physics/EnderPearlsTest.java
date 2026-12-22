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
 * A thrown ender pearl (26.3 {@code ThrownEnderpearl}, {@code ThrowableProjectile}): it leaves the eyes along the look at
 * 1.5 blocks a tick plus the thrower's last movement, loses 1% of its speed and 0.03 of its fall each tick, and on reaching
 * a solid shape carries the thrower there and costs 5 health. Using one starts a 20 tick cooldown.
 */
class EnderPearlsTest {
    private static final double EPS = 1e-6;
    private final MemoryWorld world = new MemoryWorld();
    private final PhysicsWorld terrain = new PhysicsWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());

    private PlayerPhysics standing() {
        world.fill(new Box(new Cell(-6, 63, -6), new Cell(6, 63, 6)), "minecraft:stone");
        PlayerPhysics p = new PlayerPhysics(terrain, .5, 64, .5);
        p.tick(Controls.STOP);
        p.tick(Controls.STOP);
        assertTrue(p.onGround());
        return p;
    }

    @Test
    void leavesTheEyesAlongTheLookAtPowerOnePointFive() {
        PlayerPhysics p = standing();
        assertTrue(p.throwEnderPearl());
        double[] v = p.enderPearls().velocity(0);
        assertEquals(0, v[0], EPS);
        assertEquals(0, v[1], EPS);
        assertEquals(1.5, v[2], EPS);
    }

    @Test
    void dragThenGravityEachTick() {
        PlayerPhysics p = standing();
        p.pitch(-45);
        p.throwEnderPearl();
        double[] v0 = p.enderPearls().velocity(0);
        p.tick(Controls.STOP);
        double[] v1 = p.enderPearls().velocity(0);
        assertEquals(v0[2] * .99, v1[2], EPS);
        assertEquals((v0[1] - .03) * .99, v1[1], EPS);
    }

    @Test
    void thrownAtTheFloorItCarriesTheThrowerThereAndCostsFive() {
        PlayerPhysics p = standing();
        p.pitch(90);
        p.throwEnderPearl();
        for (int i = 0; i < 4; i++) p.tick(Controls.STOP);
        assertEquals(5, p.hurt(), EPS);
        assertEquals(0, p.fallTaken(), EPS, "the five is not a landing");
        assertEquals(64, p.y(), .01);
        assertTrue(p.enderPearls().isEmpty());
    }

    @Test
    void thrownAcrossAGapTheThrowerArrivesOnTheFarSide() {
        PlayerPhysics p = standing();
        world.fill(new Box(new Cell(-6, 63, 2), new Cell(6, 63, 5)), "minecraft:air");
        world.fill(new Box(new Cell(-6, 63, 6), new Cell(6, 63, 30)), "minecraft:stone");
        p.pitch(-5);
        p.throwEnderPearl();
        for (int i = 0; i < 40 && p.hurt() == 0; i++) p.tick(Controls.STOP);
        assertEquals(5, p.hurt(), EPS);
        assertTrue(p.z() > 6, "past the gap, was " + p.z());
        for (int i = 0; i < 10; i++) p.tick(Controls.STOP);
        assertEquals(64, p.y(), .01);
    }

    @Test
    void theArrivalKeepsNoMomentum() {
        PlayerPhysics p = standing();
        p.pitch(90);
        p.throwEnderPearl();
        for (int i = 0; i < 4; i++) p.tick(Controls.STOP);
        assertEquals(0, p.moved()[2], EPS);
    }

    @Test
    void anotherThrowWaitsOutTheTwentyTickCooldown() {
        PlayerPhysics p = standing();
        p.pitch(-80);
        assertTrue(p.throwEnderPearl());
        assertEquals(20, p.enderPearls().cooldown());
        assertFalse(p.throwEnderPearl());
        for (int i = 0; i < 19; i++) p.tick(Controls.STOP);
        assertFalse(p.throwEnderPearl());
        p.tick(Controls.STOP);
        assertEquals(0, p.enderPearls().cooldown());
        assertTrue(p.throwEnderPearl());
    }

    @Test
    void pastTheEdgeItFallsIntoTheVoidAndMovesNobody() {
        PlayerPhysics p = standing();
        p.throwEnderPearl();
        for (int i = 0; i < 400; i++) p.tick(Controls.STOP);
        assertEquals(0, p.hurt(), EPS);
        assertEquals(.5, p.x(), EPS);
        assertTrue(p.enderPearls().isEmpty(), "dropped once below the world");
    }
}
