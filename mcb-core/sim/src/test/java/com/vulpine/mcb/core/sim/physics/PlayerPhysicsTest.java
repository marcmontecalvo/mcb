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

    private void fall() {
        for (int i = 0; i < 120 && !player.onGround(); i++) run(1, Controls.STOP);
        assertTrue(player.onGround());
    }

    @Test
    void landingWhereALaunchBeganCostsNothing() {
        // LivingEntity.causeFallDamage: a wind charge's own burst is remembered, and only the drop below it counts
        floor(-2, 6);
        player.launch(12);
        fall();
        assertEquals(0, player.fallTaken(), 1e-9);
    }

    @Test
    void landingBelowALaunchCostsTheDropBelowIt() {
        floor(-2, 6);
        world.fill(new Box(new Cell(-2, 63, -3), new Cell(6, 63, 3)), "minecraft:air");
        world.fill(new Box(new Cell(-2, 53, -3), new Cell(6, 53, 3)), "minecraft:stone");
        player.launch(6);
        fall();
        assertEquals(54, player.y(), 1e-9);
        assertEquals(7, player.fallTaken(), 1e-9, "10 blocks down, 3 of them free");
    }

    @Test
    void theNextFallAfterALaunchCountsInFull() {
        floor(-2, 6);
        player.launch(6);
        fall();
        player.place(player.x(), 74, player.z());
        fall();
        assertEquals(7, player.fallTaken(), 1e-9);
    }

    @Test
    void aBodyPutSomewhereMidLaunchRidesItNoMore() {
        floor(-2, 6);
        player.launch(6);
        run(3, Controls.STOP);
        player.place(player.x(), 74, player.z());
        fall();
        assertEquals(7, player.fallTaken(), 1e-9);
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

    /** Water drag is vanilla's float 0.8F; recording riptide-2, ticks 0 and 1. */
    @Test
    void aBodyRisingInWaterSlowsByVanillasFloatDrag() {
        world.fill(new Box(new Cell(-1, 56, -1), new Cell(1, 70, 1)), "minecraft:water[level=0]");
        player.place(.5, 60, .5);
        player.velocity(0, .04422080826014228, 0);
        run(1, Controls.STOP);
        assertEquals(.03037664713526694, player.vy(), 1e-12);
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

    private double slideAfter(int ticks, Controls controls) {
        double from = player.x();
        run(ticks, controls);
        return player.x() - from;
    }

    @Test
    void usingAnItemSlowsTheWalkToAFifth() {
        floor(-5, 40);
        run(30, forward());
        double walked = slideAfter(10, forward());
        player.using(true);
        run(30, forward());
        double eating = slideAfter(10, forward());
        assertEquals(.2, eating / walked, .02);
    }

    @Test
    void swiftSneakQuickensASneak() {
        floor(-5, 40);
        run(30, forward().withSneak(true));
        double plain = slideAfter(10, forward().withSneak(true));
        player.swiftSneak(3);
        run(30, forward().withSneak(true));
        double swift = slideAfter(10, forward().withSneak(true));
        assertEquals(.75 / .3, swift / plain, .1);
    }

    @Test
    void aSprintEndsWhenTooHungry() {
        floor(-5, 40);
        player.food(6);
        run(5, forward().withSprint(true));
        assertFalse(player.sprinting());
        player.food(20);
        run(5, forward().withSprint(true));
        assertTrue(player.sprinting());
    }

    // --- item use and crawling (26.3: LocalPlayer.aiStep scales the keys by 0.2 using an item, by the sneaking speed crouching or crawling)

    private double walked(int ticks, Controls controls, boolean using) {
        floor(-5, 60);
        player.using(using);
        run(1, Controls.STOP); // the use reaches the keys a tick later
        double from = player.x();
        run(ticks, controls);
        return player.x() - from;
    }

    @Test
    void usingAnItemScalesTheKeysToAFifth() {
        double plain = walked(10, forward(), false);
        player.place(.5, 64, .5);
        player.velocity(0, 0, 0);
        double eating = walked(10, forward(), true);
        assertEquals((double) (.2f * .98f) / .98f, eating / plain, 1e-9);
    }

    @Test
    void usingAnItemEndsASprintAndBlocksStartingOne() {
        floor(-5, 60);
        run(8, forward().withSprint(true));
        assertTrue(player.sprinting());
        player.using(true);
        // live recordings use-eat-*: the keys are read before the tick's own item use, so it bites a tick later
        run(1, forward().withSprint(true));
        assertTrue(player.sprinting());
        run(1, forward().withSprint(true));
        assertFalse(player.sprinting());
        run(5, forward().withSprint(true));
        assertFalse(player.sprinting());
    }

    @Test
    void usingAnItemWhileSneakingMultipliesBothSlowdowns() {
        double plain = walked(10, forward(), false);
        player.place(.5, 64, .5);
        player.velocity(0, 0, 0);
        double both = walked(10, forward().withSneak(true), true);
        assertEquals((double) (.2f * .3f * .98f) / .98f, both / plain, 1e-9);
    }

    @Test
    void standingFitsInTheOpenAndHasTheFullBoxAndEye() {
        floor(-2, 6);
        run(2, Controls.STOP);
        assertEquals("STANDING", player.pose());
        assertEquals((double) 1.8f, player.height(), 1e-9); // EntityDimensions are floats
        assertEquals(1.62f, player.eye(), 1e-9);
    }

    @Test
    void sneakingShrinksTheBoxToAnAndAHalfBlocksAndLowersTheEye() {
        floor(-2, 6);
        run(2, Controls.STOP.withSneak(true));
        assertEquals("CROUCHING", player.pose());
        assertEquals(1.5, player.height(), 1e-9);
        assertEquals(1.27f, player.eye(), 1e-9);
    }

    @Test
    void aGapOfOneAndAHalfCrouchesABodyUnderItAndLetsASneakerThrough() {
        floor(-2, 12);
        for (int x = 3; x <= 5; x++) for (int z = -1; z <= 1; z++) block(x, 65, z, "minecraft:stone_slab[type=top]"); // 1.5 free
        player.place(1.5, 64, .5);
        run(30, forward());
        assertTrue(player.x() < 3 - .3 + 1e-6, "standing, it stops at the edge: " + player.x());
        run(100, forward().withSneak(true));
        assertTrue(player.x() > 5.5, "crouching, it walks under: " + player.x());
        player.place(4.5, 64, .5);
        run(3, Controls.STOP);
        assertEquals("CROUCHING", player.pose(), "the standing box does not fit under it, the crouching one does");
    }

    @Test
    void aGapOfOneBlockCrawlsABodyUnderItAtTheSneakSpeed() {
        floor(-2, 12);
        for (int x = 3; x <= 8; x++) for (int z = -1; z <= 1; z++) block(x, 65, z, "minecraft:stone"); // one block free
        player.place(4.5, 64, .5);
        run(3, Controls.STOP);
        assertEquals("SWIMMING", player.pose());
        assertEquals((double) .6f, player.height(), 1e-9);
        assertEquals(.4f, player.eye(), 1e-9);
        double from = player.x();
        run(6, forward());
        double crawl = player.x() - from;
        assertTrue(crawl > 0);
        floor(-12, -6); // open ground to compare with
        player.place(-10, 64, .5);
        player.velocity(0, 0, 0);
        run(3, Controls.STOP);
        assertEquals("STANDING", player.pose());
        double plainFrom = player.x();
        run(6, forward());
        assertEquals((double) (.3f * .98f) / .98f, crawl / (player.x() - plainFrom), 1e-9);
    }

    @Test
    void aCrawlerStandsUpOnceTheCeilingIsBehindIt() {
        floor(-2, 12);
        for (int x = 3; x <= 4; x++) for (int z = -1; z <= 1; z++) block(x, 65, z, "minecraft:stone");
        player.place(3.5, 64, .5);
        run(3, Controls.STOP);
        assertEquals("SWIMMING", player.pose());
        run(40, forward());
        assertTrue(player.x() > 5.5);
        assertEquals("STANDING", player.pose());
        assertEquals((double) 1.8f, player.height(), 1e-9);
    }

    @Test
    void aBodyThatCannotStandStaysCrouchedWhenTheCrouchFitsAndItsBoxFollowsThePose() {
        floor(-2, 6);
        run(2, Controls.STOP.withSneak(true));
        assertEquals(1.5, player.box().maxY() - player.box().minY(), 1e-9);
    }
}
