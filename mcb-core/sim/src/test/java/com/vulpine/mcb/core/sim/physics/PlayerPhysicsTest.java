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

/** Motion numbers are the vanilla game's, so the route motor's own predictions hold over this player. */
class PlayerPhysicsTest {
    private final MemoryWorld world = new MemoryWorld();
    private final PhysicsWorld terrain = new PhysicsWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());
    /** Yaw -90 looks along +x. */
    private final PlayerPhysics player = new PlayerPhysics(terrain, .5, 64, .5);

    PlayerPhysicsTest() {
        player.yaw(-90);
    }

    private void block(int x, int y, int z, String state) {
        world.set(new Cell(x, y, z), state);
    }

    private void floor(int x0, int x1) {
        world.fill(new Box(new Cell(x0, 63, -3), new Cell(x1, 63, 3)), "minecraft:stone");
        run(2, Controls.STOP); // onto the new floor
    }

    private void run(int ticks, Controls controls) {
        for (int i = 0; i < ticks; i++) player.tick(controls);
    }

    private static Controls forward() {
        return Controls.STOP.withForward(1);
    }

    private static Controls jump() {
        return Controls.STOP.withJump(true);
    }

    @Test
    void aLaunchCarriesTheBodyTheAskedRiseThenItFallsBackAndLands() {
        floor(-2, 6);
        for (double rise : new double[] {3, 6, 7}) {
            player.launch(rise);
            assertFalse(player.onGround());
            double top = player.y();
            for (int i = 0; i < 80 && !player.onGround(); i++) {
                run(1, Controls.STOP);
                top = Math.max(top, player.y());
            }
            assertEquals(64 + rise, top, .05, "peak for a rise of " + rise);
            assertTrue(player.onGround());
            assertEquals(64, player.y(), 1e-9);
        }
    }

    @Test
    void aSmallLaunchStillLeavesTheGround() {
        floor(-2, 6);
        player.launch(1);
        run(1, Controls.STOP);
        assertTrue(player.y() > 64);
    }

    @Test
    void walksAndSprintsAtTheGamesSpeeds() {
        floor(-2, 60);
        run(20, forward());
        double before = player.x();
        run(20, forward());
        assertEquals(4.317, player.x() - before, .02);
        run(20, forward().withSprint(true));
        before = player.x();
        run(20, forward().withSprint(true));
        assertEquals(5.612, player.x() - before, .02);
        assertTrue(player.onGround());
        assertEquals(64, player.y(), 1e-9);
    }

    @Test
    void sneakingIsSlowAndStopsAtAnEdge() {
        floor(-2, 2);
        run(5, forward().withSneak(true));
        double before = player.x();
        run(20, forward().withSneak(true));
        assertEquals(1.295, player.x() - before, .03);
        run(100, forward().withSneak(true));
        assertEquals(64, player.y(), 1e-9);
        assertTrue(player.x() < 3.31 && player.x() > 3.1, "at the edge: " + player.x());
    }

    @Test
    void aJumpRisesOneAndAQuarterBlocks() {
        floor(-2, 2);
        double top = 64;
        for (int i = 0; i < 12; i++) {
            player.tick(i == 0 ? jump() : Controls.STOP);
            top = Math.max(top, player.y());
        }
        assertEquals(65.252, top, .01);
        run(3, Controls.STOP);
        assertTrue(player.onGround());
        assertEquals(0, player.takeDamage(), 1e-9);
    }

    @Test
    void stepsUpASlabButNotAFullBlock() {
        floor(-2, 20);
        block(3, 64, 0, "minecraft:stone_slab[type=bottom,waterlogged=false]");
        block(6, 64, 0, "minecraft:stone");
        run(35, forward());
        assertEquals(5.7, player.x(), .01);
        assertEquals(64, player.y(), 1e-9);
        assertTrue(player.horizontalCollision());
        run(8, forward().withJump(true));
        run(6, forward());
        assertEquals(65, player.y(), 1e-9);
        assertTrue(player.x() > 6);
    }

    @Test
    void fallsAndTellsWhatTheLandingCost() {
        block(0, 57, 0, "minecraft:stone");
        run(60, Controls.STOP);
        assertEquals(58, player.y(), 1e-9);
        assertEquals(3, player.takeDamage(), 1e-9);
        assertEquals(0, player.takeDamage(), 1e-9);
    }

    @Test
    void waterBreaksTheFallAndAHeldJumpSwimsUp() {
        world.fill(new Box(new Cell(-1, 56, -1), new Cell(1, 60, 1)), "minecraft:water[level=0]");
        world.fill(new Box(new Cell(-1, 55, -1), new Cell(1, 55, 1)), "minecraft:stone");
        run(60, Controls.STOP);
        assertEquals(0, player.takeDamage(), 1e-9);
        assertTrue(player.inWater());
        run(120, Controls.STOP);
        assertEquals(56, player.y(), 1e-6);
        assertTrue(player.eyeInWater());
        run(120, jump());
        assertTrue(player.y() > 59.4, "floating at the surface: " + player.y());
        assertFalse(player.eyeInWater());
    }

    @Test
    void climbsALadderHoldingForwardAndSlidesDownSlowly() {
        floor(-2, 4);
        world.fill(new Box(new Cell(1, 64, 0), new Cell(1, 69, 0)), "minecraft:stone");
        world.fill(new Box(new Cell(0, 64, 0), new Cell(0, 69, 0)), "minecraft:ladder[facing=west,waterlogged=false]");
        run(20, forward());
        assertTrue(player.y() > 65.5, "climbed to " + player.y());
        double before = player.y();
        run(5, Controls.STOP);
        assertTrue(before - player.y() <= .76 && before - player.y() > .1, "slid " + (before - player.y()));
        double held = player.y();
        run(10, Controls.STOP.withSneak(true));
        assertEquals(held, player.y(), .16);
        assertEquals(0, player.takeDamage(), 1e-9);
    }

    @Test
    void scaffoldingIsClimbedFromInsideStoodOnAndSunkThroughSneaking() {
        floor(-2, 4);
        String scaffold = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
        world.fill(new Box(new Cell(0, 64, 0), new Cell(0, 67, 0)), scaffold);
        run(40, jump());
        assertTrue(player.y() >= 67.9, "climbed to " + player.y());
        run(20, Controls.STOP);
        assertEquals(68, player.y(), 1e-6);
        assertTrue(player.onGround());
        run(10, Controls.STOP.withSneak(true));
        assertTrue(player.y() < 67.2, "sank to " + player.y());
        run(60, Controls.STOP);
        assertEquals(0, player.takeDamage(), 1e-9);
    }

    @Test
    void unknownTerrainHoldsTheBodyInsteadOfSwallowingIt() {
        world.unload(new Cell(0, 63, 0));
        run(10, Controls.STOP);
        assertEquals(64, player.y(), 1e-9);
    }

    @Test
    void twoBodiesPushApart() {
        floor(-2, 4);
        var other = new PlayerPhysics(terrain, .9, 64, .5);
        for (int i = 0; i < 20; i++) {
            player.pushApart(other);
            player.tick(Controls.STOP);
            other.tick(Controls.STOP);
        }
        assertTrue(other.x() - player.x() >= .59, "apart by " + (other.x() - player.x()));
    }

    @Test
    void theSprintJumpCarriesAcrossATwoBlockGap() {
        floor(-2, 3);
        floor(6, 12);
        while (player.x() < 3.6) player.tick(forward().withSprint(true));
        player.tick(forward().withSprint(true).withJump(true));
        run(14, forward().withSprint(true));
        assertTrue(player.x() > 6 && player.y() == 64 && player.onGround(), player.x() + " " + player.y());
    }

    @Test
    void doorsStopTheBodyUntilTheyOpen() {
        floor(-2, 9);
        for (int z = -3; z <= 3; z++) for (int y = 64; y < 67; y++) block(3, y, z, "minecraft:stone");
        String door = "minecraft:oak_door[facing=east,half=%s,hinge=left,open=%s,powered=false]";
        block(3, 64, 0, door.formatted("lower", "false"));
        block(3, 65, 0, door.formatted("upper", "false"));
        run(30, forward());
        assertTrue(player.x() < 3);
        block(3, 64, 0, door.formatted("lower", "true"));
        block(3, 65, 0, door.formatted("upper", "true"));
        run(30, forward());
        assertTrue(player.x() > 4);
    }

    @Test
    void remembersHowFarItMovedForHunger() {
        floor(-2, 30);
        run(20, forward().withSprint(true));
        assertTrue(player.takeSprinted() > 4);
        assertEquals(0, player.takeSprinted(), 1e-9);
        player.tick(forward().withSprint(true).withJump(true));
        assertTrue(player.takeJumped());
        assertFalse(player.takeJumped());
    }
}
