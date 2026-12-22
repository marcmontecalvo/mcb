package com.vulpine.mcb.core.sim.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import org.junit.jupiter.api.Test;

/**
 * A thrown wind charge (26.3 {@code WindChargeItem.use} and {@code AbstractWindCharge}): it leaves the eyes along the look
 * at 1.5 blocks a tick plus the thrower's last movement, flies straight, and bursts a quarter block off the face it hits.
 */
class WindChargesTest {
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
    void thrownAtTheFeetItBurstsAfterTheSecondTicksTravelAndLiftsTheThrowerOnTheThird() {
        PlayerPhysics p = standing();
        p.pitch(90);
        p.throwWindCharge();
        p.tick(Controls.STOP);
        assertEquals(64, p.y(), EPS, "the charge is still on its way down");
        double resting = p.vy();
        p.tick(Controls.STOP);
        // live recording windcharge-down-stand: the charge ticks after the body, so the push is in the motion
        // at the end of this tick but the body has not moved on it yet
        assertEquals(64, p.y(), EPS);
        assertTrue(p.vy() > resting + .5, "pushed by the burst, was " + p.vy());
        double pushed = p.vy();
        p.tick(Controls.STOP);
        assertEquals(64 + pushed, p.y(), EPS);
    }

    @Test
    void thrownIntoOpenAirItPushesNothing() {
        PlayerPhysics p = standing();
        p.throwWindCharge();
        for (int i = 0; i < 20; i++) p.tick(Controls.STOP);
        assertEquals(.5, p.x(), EPS);
        assertEquals(64, p.y(), EPS);
        assertEquals(.5, p.z(), EPS);
    }

    @Test
    void thrownAtAWallCloseAheadItPushesTheThrowerBack() {
        PlayerPhysics p = standing();
        world.fill(new Box(new Cell(-2, 64, 2), new Cell(2, 67, 2)), "minecraft:stone"); // face at z 2, yaw 0 looks +z
        p.throwWindCharge();
        for (int i = 0; i < 5; i++) p.tick(Controls.STOP);
        assertTrue(p.z() < .5, "pushed away from the wall, was " + p.z());
    }

    @Test
    void theThrowersLastMovementIsAddedToTheCharge() {
        PlayerPhysics p = new PlayerPhysics(terrain, .5, 70, .5);
        p.velocity(0, 0, 1);
        p.tick(Controls.STOP);
        double[] moved = p.moved();
        p.throwWindCharge();
        double[] v = p.windCharges().velocity(0);
        assertEquals(moved[1], v[1], EPS);
        assertEquals(1.5 + moved[2], v[2], EPS);
    }

    @Test
    void onTheGroundOnlyTheLevelMovementIsAdded() {
        PlayerPhysics p = standing();
        p.throwWindCharge();
        assertEquals(0, p.windCharges().velocity(0)[1], EPS);
    }
}
