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

/** The numbers are the 26.3 game's: block properties, Entity.move, LivingEntity.travel, HoneyBlock, SlimeBlock, BubbleColumnBlock, FlowingFluid. */
class BlockEffectsTest {
    private static final double TOLERANCE = 1e-9;
    private static final double GRAVITY = .08, DRAG = .98f;
    /** The client scales the movement keys by 0.98 before they reach travel. */
    private static final double KEYS = .98f;

    private final MemoryWorld world = new MemoryWorld();
    private final PhysicsWorld terrain = new PhysicsWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());
    private final PlayerPhysics player = new PlayerPhysics(terrain, .5, 64, .5);

    BlockEffectsTest() {
        player.yaw(-90);
    }

    private void floor(String block) {
        world.fill(new Box(new Cell(-6, 63, -6), new Cell(8, 63, 6)), block);
        run(3, Controls.STOP);
    }

    private void run(int ticks, Controls c) {
        for (int i = 0; i < ticks; i++) player.tick(c);
    }

    private static Controls forward() {
        return Controls.STOP.withForward(1);
    }

    private double afterOneStep(String block) {
        floor(block);
        player.velocity(.2, 0, 0);
        player.tick(Controls.STOP);
        return player.vx();
    }

    // ---- slipperiness -------------------------------------------------------------------------------

    @Test
    void stoneKeepsTheDefaultSlipperiness() {
        assertEquals(.2 * (.6f * .91f), afterOneStep("minecraft:stone"), TOLERANCE);
    }

    @Test
    void iceAndPackedIceSlipAt98() {
        assertEquals(.2 * (.98f * .91f), afterOneStep("minecraft:ice"), TOLERANCE);
    }

    @Test
    void packedIceSlipsLikeIce() {
        assertEquals(.2 * (.98f * .91f), afterOneStep("minecraft:packed_ice"), TOLERANCE);
    }

    @Test
    void brittleIceSlipsLikeIce() {
        assertEquals(.2 * (.98f * .91f), afterOneStep("minecraft:brittle_ice"), TOLERANCE);
    }

    @Test
    void blueIceSlipsAt989() {
        assertEquals(.2 * (.989f * .91f), afterOneStep("minecraft:blue_ice"), TOLERANCE);
    }

    @Test
    void iceCutsTheGroundPushByTheCubeOfItsFriction() {
        floor("minecraft:ice");
        player.tick(forward());
        // Entity.getFrictionInfluencedSpeed: 0.1 * 0.21600002 / 0.98^3 on the keys (the block's own friction, as the
        // live recording of ice shows), then the friction of the same tick (0.98 * 0.91)
        float block = .98f;
        assertEquals(KEYS * .1f * (0.21600002f / (block * block * block)) * (block * .91f), player.vx(), TOLERANCE);
    }

    @Test
    void stonePushIsTheBareWalkingSpeed() {
        floor("minecraft:stone");
        player.tick(forward());
        assertEquals(KEYS * .1f * (.6f * .91f), player.vx(), TOLERANCE);
    }

    @Test
    void airKeepsMomentumOnIceAfterJumping() {
        floor("minecraft:ice");
        player.place(.5, 66, .5);
        player.velocity(.2, .5, 0);
        player.tick(Controls.STOP);
        assertEquals(.2 * .91f, player.vx(), TOLERANCE);
    }

    // ---- slime ---------------------------------------------------------------------------------------

    @Test
    void walkingOnSlimeSlowsTheSideSpeedAfterTheStep() {
        floor("minecraft:slime_block");
        double vyAfter = (0 - GRAVITY) * DRAG;
        player.velocity(.2, vyAfter, 0); // at rest a body carries its fall, which is what finds the floor
        player.tick(Controls.STOP);
        double slowed = .2 * (.8f * .91f) * (.4 + Math.abs(vyAfter) * .2);
        assertEquals(slowed, player.vx(), TOLERANCE);
    }

    @Test
    void sneakingOnSlimeKeepsTheSideSpeed() {
        floor("minecraft:slime_block");
        player.velocity(.2, 0, 0);
        player.tick(Controls.STOP.withSneak(true));
        assertTrue(player.vx() > .2 * (.8f * .91f) * .5);
    }

    @Test
    void fallingOntoSlimeBouncesBack() {
        floor("minecraft:slime_block");
        player.place(.5, 70, .5);
        player.velocity(0, 0, 0);
        double wanted, y;
        do {
            wanted = player.vy();
            y = player.y();
            player.tick(Controls.STOP);
        } while (!player.onGround());
        // the landing tick: the move asked for `wanted` and got `moved`; the game returns the rest of the fall as a bounce
        double ratio = (player.y() - y) / wanted;
        double bounce = (ratio * GRAVITY - wanted) * (1 + ratio * (DRAG - 1));
        assertEquals((bounce - GRAVITY) * DRAG, player.vy(), 1e-6);
        assertTrue(player.vy() > 0);
        assertEquals(0, player.fallTaken(), TOLERANCE);
    }

    @Test
    void sneakingOnSlimeDoesNotBounce() {
        floor("minecraft:slime_block");
        player.place(.5, 70, .5);
        player.velocity(0, 0, 0);
        do {
            player.tick(Controls.STOP.withSneak(true));
        } while (!player.onGround());
        assertEquals((0 - GRAVITY) * DRAG, player.vy(), TOLERANCE);
        // SlimeBlock.fallOn: a body suppressing the bounce skips the damage call altogether
        assertEquals(0, player.fallTaken(), TOLERANCE);
    }

    @Test
    void slowFallOntoSlimeDoesNotBounce() {
        floor("minecraft:slime_block");
        player.place(.5, 64.5, .5);
        player.velocity(0, -.05, 0);
        run(3, Controls.STOP);
        assertTrue(player.vy() <= 0);
    }

    // ---- honey ---------------------------------------------------------------------------------------

    @Test
    void honeyJumpsHalfAsHigh() {
        floor("minecraft:honey_block");
        run(2, Controls.STOP);
        player.tick(Controls.STOP.withJump(true));
        assertEquals((.42f * .5f - GRAVITY) * DRAG, player.vy(), TOLERANCE);
    }

    @Test
    void honeySlowsWalkingToFortyPercent() {
        floor("minecraft:honey_block");
        player.velocity(.2, 0, 0);
        player.tick(Controls.STOP);
        assertEquals(.2 * .4f * (.6f * .91f), player.vx(), TOLERANCE);
    }

    @Test
    void honeyWallBrakesAFallToASlide() {
        world.fill(new Box(new Cell(1, 55, -3), new Cell(1, 75, 3)), "minecraft:honey_block");
        player.place(.72, 64, .5);
        player.velocity(0, -.5, .2);
        player.tick(Controls.STOP);
        double fallen = (-.5 - GRAVITY) * DRAG;
        double oldDy = fallen / DRAG + GRAVITY;
        double factor = -.05 / oldDy;
        // HoneyBlock multiplies by the float 0.98F
        assertEquals((-.05 - GRAVITY) * 0.9800000190734863, player.vy(), TOLERANCE);
        assertEquals(.2 * .91 * factor, player.vz(), TOLERANCE);
        assertEquals(64 - player.y(), player.fallDistance(), TOLERANCE, "only the tick's own drop is left");
    }

    @Test
    void honeyWallDoesNotHoldASlowFall() {
        world.fill(new Box(new Cell(1, 55, -3), new Cell(1, 75, 3)), "minecraft:honey_block");
        player.place(.72, 64, .5);
        player.velocity(0, -.01, 0);
        player.tick(Controls.STOP);
        assertEquals((-.01 - GRAVITY) * DRAG, player.vy(), TOLERANCE);
    }

    @Test
    void honeyDoesNothingToABodyInTheMiddleOfItsColumnTop() {
        world.fill(new Box(new Cell(0, 55, 0), new Cell(0, 62, 0)), "minecraft:honey_block");
        player.place(.5, 64, .5);
        player.velocity(0, -.5, 0);
        player.tick(Controls.STOP);
        assertEquals((-.5 - GRAVITY) * DRAG, player.vy(), TOLERANCE);
    }

    // ---- soul sand -----------------------------------------------------------------------------------

    @Test
    void soulSandSlowsTheBodyToFortyPercent() {
        floor("minecraft:soul_sand");
        player.velocity(.2, 0, 0);
        player.tick(Controls.STOP);
        assertEquals(.2 * .4f * (.6f * .91f), player.vx(), TOLERANCE);
    }

    @Test
    void soulSpeedRemovesTheSlowdownAndAddsSpeed() {
        floor("minecraft:soul_sand");
        player.soulSpeed(1);
        player.tick(forward());
        assertEquals(KEYS * (float) (.1f + (double) .0405f) * (.6f * .91f), player.vx(), TOLERANCE);
    }

    @Test
    void soulSpeedLevelThreeIsFaster() {
        floor("minecraft:soul_soil");
        player.soulSpeed(3);
        player.tick(forward());
        assertEquals(KEYS * (float) (.1f + (double) (.0405f + .0105f * 2)) * (.6f * .91f), player.vx(), TOLERANCE);
    }

    @Test
    void soulSpeedDoesNothingOnStone() {
        floor("minecraft:stone");
        player.soulSpeed(3);
        player.tick(forward());
        assertEquals(KEYS * .1f * (.6f * .91f), player.vx(), TOLERANCE);
    }

    @Test
    void soulSpeedSprintsAtThirtyPercentMore() {
        floor("minecraft:soul_sand");
        player.soulSpeed(1);
        player.tick(forward().withSprint(true));
        assertEquals(KEYS * (float) (.1f + (double) .0405f) * 1.3 * (.6f * .91f), player.vx(), 1e-6);
    }

    // ---- bubble columns ------------------------------------------------------------------------------

    private void column(String bubble, int top) {
        world.fill(new Box(new Cell(-1, 63, -1), new Cell(1, 63, 1)), "minecraft:soul_sand");
        world.fill(new Box(new Cell(0, 64, 0), new Cell(0, top, 0)), bubble);
    }

    private void plainWater(int top) {
        world.fill(new Box(new Cell(-1, 63, -1), new Cell(1, 63, 1)), "minecraft:soul_sand");
        world.fill(new Box(new Cell(0, 64, 0), new Cell(0, top, 0)), "minecraft:water[level=0]");
    }

    private double vyAfterOneTick(double y) {
        player.place(.5, y, .5);
        player.velocity(0, 0, 0);
        player.tick(Controls.STOP);
        return player.vy();
    }

    @Test
    void anUpwardColumnLiftsABodyInsideIt() {
        plainWater(70);
        double still = vyAfterOneTick(64.5);
        column("minecraft:bubble_column[drag=false]", 70);
        double lifted = vyAfterOneTick(64.5);
        // the 1.8 tall box touches three cells of the column, each adds 0.06
        assertEquals(still + 3 * .06, lifted, TOLERANCE);
    }

    @Test
    void aDownwardColumnPullsABodyInsideIt() {
        plainWater(70);
        double still = vyAfterOneTick(64.5);
        column("minecraft:bubble_column[drag=true]", 70);
        double pulled = vyAfterOneTick(64.5);
        assertEquals(still - 3 * .03, pulled, TOLERANCE);
    }

    @Test
    void anUpwardColumnCapsTheInsideSpeed() {
        column("minecraft:bubble_column[drag=false]", 70);
        player.place(.5, 64.5, .5);
        player.velocity(0, .69, 0);
        player.tick(Controls.STOP);
        assertTrue(player.vy() <= .7 + TOLERANCE);
    }

    @Test
    void theTopOfAnUpwardColumnThrowsABodyHigher() {
        plainWater(66);
        double still = vyAfterOneTick(66.2);
        column("minecraft:bubble_column[drag=false]", 66);
        double thrown = vyAfterOneTick(66.2);
        assertEquals(still + .1, thrown, TOLERANCE);
    }

    @Test
    void theTopOfADownwardColumnPullsHarder() {
        plainWater(66);
        double still = vyAfterOneTick(66.2);
        column("minecraft:bubble_column[drag=true]", 66);
        double pulled = vyAfterOneTick(66.2);
        assertEquals(still - .03, pulled, TOLERANCE);
    }

    @Test
    void aSinkingBodyMeetsTheColumnFromTheTopDownSoItsSpeedStaysCapped() {
        // recorded in 26.3: entering a drag column the sink speed settles at 0.3, not 0.3 and then the top's push on top
        column("minecraft:bubble_column[drag=true]", 66);
        player.place(.5, 65.5, .5);
        player.velocity(0, -.5, 0);
        player.tick(Controls.STOP);
        assertEquals(-.3, player.vy(), TOLERANCE);
    }

    @Test
    void theTopOfAColumnLeavesTheFallToGoOn() {
        // recorded in 26.3: a body over the top of a column, its feet above the water, keeps the distance it has fallen
        column("minecraft:bubble_column[drag=false]", 66);
        player.place(.5, 66.95, .5);
        player.velocity(0, -.02, 0);
        player.fallDistance(2);
        player.tick(Controls.STOP);
        assertTrue(player.fallDistance() > 2, "kept " + player.fallDistance());
    }

    // ---- falling into water --------------------------------------------------------------------------

    @Test
    void theMoveThatEndsInWaterForgivesTheFall() {
        // recorded in 26.3: the fall is gone on the tick the body enters the water, not the tick after
        plainWater(66);
        player.place(.5, 67.2, .5);
        player.velocity(0, -.5, 0);
        player.fallDistance(5);
        player.tick(Controls.STOP);
        assertTrue(player.y() < 66.8, "entered at " + player.y());
        assertEquals(0, player.fallDistance(), TOLERANCE);
    }

    // ---- currents ------------------------------------------------------------------------------------

    @Test
    void flowingWaterPushesDownhill() {
        world.fill(new Box(new Cell(-3, 63, -3), new Cell(8, 63, 3)), "minecraft:stone");
        world.set(new Cell(0, 64, 0), "minecraft:water[level=0]");
        for (int i = 1; i <= 6; i++) world.set(new Cell(i, 64, 0), "minecraft:water[level=" + i + "]");
        player.place(2.5, 64, .5);
        player.velocity(0, 0, 0);
        player.tick(Controls.STOP);
        // flow normalised, scaled by 0.014, then the water drag of the same tick
        assertEquals(.014 * .8, player.vx(), 1e-6);
        assertEquals(0, player.vz(), 1e-6);
    }

    @Test
    void stillWaterDoesNotPush() {
        world.fill(new Box(new Cell(-3, 63, -3), new Cell(8, 63, 3)), "minecraft:stone");
        world.fill(new Box(new Cell(-3, 64, -3), new Cell(8, 66, 3)), "minecraft:water[level=0]");
        player.place(2.5, 64, .5);
        player.velocity(0, 0, 0);
        player.tick(Controls.STOP);
        assertEquals(0, player.vx(), 1e-9);
        assertEquals(0, player.vz(), 1e-9);
    }

    // ---- beds, shelf mushrooms and berry bushes -----------------------------------------------------

    private void bouncesAt(String block, double restitution) {
        floor(block);
        player.place(.5, 70, .5);
        player.velocity(0, 0, 0);
        double wanted, y;
        do {
            wanted = player.vy();
            y = player.y();
            player.tick(Controls.STOP);
        } while (!player.onGround());
        double ratio = (player.y() - y) / wanted;
        double bounce = (ratio * GRAVITY - wanted) * (1 + ratio * (DRAG - 1)) * restitution;
        assertEquals((bounce - GRAVITY) * DRAG, player.vy(), 1e-6);
    }

    @Test
    void aBedBouncesThreeQuartersOfTheFall() {
        bouncesAt("minecraft:red_bed", .75);
    }

    @Test
    void aShelfMushroomBouncesThreeQuartersOfTheFall() {
        bouncesAt("minecraft:shelf_mushroom", .75);
    }

    @Test
    void aBerryBushHoldsTheNextMove() {
        floor("minecraft:stone");
        world.fill(new Box(new Cell(0, 64, 0), new Cell(1, 64, 0)), "minecraft:sweet_berry_bush");
        player.tick(Controls.STOP);
        player.velocity(.1, 0, 0);
        player.tick(Controls.STOP);
        assertEquals(.5 + .1 * .8, player.x(), 1e-6);
        assertEquals(0, player.vx(), TOLERANCE);
    }
}
