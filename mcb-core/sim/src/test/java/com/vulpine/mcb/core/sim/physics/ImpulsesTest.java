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
 * The shoves the game gives a body: a hit's knockback ({@code LivingEntity.knockback}) and an explosion's or a wind
 * burst's push ({@code ServerExplosion.hurtEntities}). Numbers are the 26.3 game's.
 */
class ImpulsesTest {
    private static final double EPS = 1e-9;
    private final MemoryWorld world = new MemoryWorld();
    private final PhysicsWorld terrain = new PhysicsWorld(world, ShapeTable.vanilla(), BlockTable.vanilla());
    /** In open air, feet at y 70 (eye at 71.62). */
    private final PlayerPhysics air = new PlayerPhysics(terrain, .5, 70, .5);

    private PlayerPhysics standing() {
        world.fill(new Box(new Cell(-3, 63, -3), new Cell(3, 63, 3)), "minecraft:stone");
        PlayerPhysics p = new PlayerPhysics(terrain, .5, 64, .5);
        p.tick(Controls.STOP);
        p.tick(Controls.STOP);
        assertTrue(p.onGround());
        p.velocity(0, 0, 0); // the formulas are tested from rest; the resting pull of gravity has its own test
        return p;
    }

    @Test
    void aHitOnTheGroundThrowsTheBodyAwayAndUp() {
        PlayerPhysics p = standing();
        p.impulses().knockback(.4, 1, 0, 0); p.impulses().apply(); // the attacker stands at +x
        assertEquals(-.4, p.vx(), EPS);
        assertEquals(0, p.vz(), EPS);
        assertEquals(.4, p.vy(), EPS);
    }

    @Test
    void theLiftBuildsOnHalfTheSpeedTheBodyAlreadyHas() {
        PlayerPhysics p = standing();
        p.velocity(0, -.0784, 0); // what resting on the ground leaves of gravity each tick
        p.impulses().knockback(.4, 1, 0, 0); p.impulses().apply();
        assertEquals(-.0784 / 2 + .4, p.vy(), EPS);
    }

    @Test
    void theDirectionIsNormalizedAndStrengthIsAlongIt() {
        PlayerPhysics p = standing();
        p.impulses().knockback(.5, 3, -4, 0); p.impulses().apply();
        assertEquals(-.3, p.vx(), EPS);
        assertEquals(.4, p.vz(), EPS);
    }

    @Test
    void motionAlreadyCarriedIsHalvedBeforeTheShove() {
        PlayerPhysics p = standing();
        p.velocity(.2, 0, -.1);
        p.impulses().knockback(.4, 1, 0, 0); p.impulses().apply();
        assertEquals(.2 / 2 - .4, p.vx(), EPS);
        assertEquals(-.1 / 2, p.vz(), EPS);
    }

    @Test
    void anAirborneBodyKeepsItsFallSpeedAndGetsNoLift() {
        air.velocity(0, -.5, 0);
        air.impulses().knockback(.4, 1, 0, 0); air.impulses().apply();
        assertEquals(-.4, air.vx(), EPS);
        assertEquals(-.5, air.vy(), EPS);
    }

    @Test
    void theLiftOnTheGroundIsHalfItsRiseAndTheStrengthButNeverOverPointFour() {
        PlayerPhysics p = standing();
        p.impulses().knockback(.2, 1, 0, 0); p.impulses().apply();
        assertEquals(.2, p.vy(), EPS);
        PlayerPhysics q = standing();
        q.impulses().knockback(.9, 1, 0, 0); q.impulses().apply();
        assertEquals(.4, q.vy(), EPS);
    }

    @Test
    void resistanceScalesTheStrengthAndFullResistanceMovesNothing() {
        PlayerPhysics half = standing();
        half.impulses().knockback(.4, 1, 0, .5); half.impulses().apply();
        assertEquals(-.2, half.vx(), EPS);
        assertEquals(.2, half.vy(), EPS);
        PlayerPhysics full = standing();
        full.velocity(.1, 0, 0);
        full.impulses().knockback(.4, 1, 0, 1); full.impulses().apply();
        assertEquals(.1, full.vx(), EPS); // returns before even the halving
        assertEquals(0, full.vy(), EPS);
    }

    @Test
    void aHitFromInsideTheBodyPicksNoDirectionButStillShoves() {
        PlayerPhysics p = standing();
        p.impulses().knockback(.4, 0, 0, 0); p.impulses().apply();
        assertEquals(.4, Math.hypot(p.vx(), p.vz()), EPS);
    }

    @Test
    void aWindBurstPushesAlongTheLineFromItsCentreToTheEyes() {
        // feet 1 block above the burst's centre: reach 1 / (2 * 1.2), push 1.22 along +y (eye is straight above)
        air.impulses().windBurst(.5, 69, .5); air.impulses().apply();
        double expected = (1 - 1 / 2.4) * 1.22;
        assertEquals(expected, air.vy(), 1e-6);
        assertEquals(0, air.vx(), EPS);
        assertEquals(0, air.vz(), EPS);
    }

    @Test
    void anExplosionPushesInAdditionToTheMotionAlreadyCarried() {
        air.velocity(.3, -.2, 0);
        air.impulses().explosion(.5, 69, .5, 1.2, 1.22, 0); air.impulses().apply();
        assertEquals(.3, air.vx(), EPS);
        assertEquals(-.2 + (1 - 1 / 2.4) * 1.22, air.vy(), 1e-6);
    }

    @Test
    void beyondTwiceTheRadiusNothingHappens() {
        air.impulses().windBurst(.5, 70 - 2.5, .5); air.impulses().apply(); // feet 2.5 away, reach 2.4
        assertEquals(0, air.vy(), EPS);
    }

    @Test
    void theMultiplierAndTheResistanceScaleThePush() {
        PlayerPhysics a = new PlayerPhysics(terrain, .5, 70, .5);
        a.impulses().explosion(.5, 69, .5, 1.2, 2.44, 0); a.impulses().apply();
        assertEquals(2 * (1 - 1 / 2.4) * 1.22, a.vy(), 1e-6);
        PlayerPhysics b = new PlayerPhysics(terrain, .5, 70, .5);
        b.impulses().explosion(.5, 69, .5, 1.2, 1.22, .75); b.impulses().apply();
        assertEquals(.25 * (1 - 1 / 2.4) * 1.22, b.vy(), 1e-6);
        PlayerPhysics c = new PlayerPhysics(terrain, .5, 70, .5);
        c.impulses().explosion(.5, 69, .5, 1.2, 0, 0); c.impulses().apply();
        assertEquals(0, c.vy(), EPS);
    }

    @Test
    void aBurstCentredOnTheEyesStillShovesAlongAnArbitraryNonZeroLine() {
        // centre at the eye's own height beside the body: the push is horizontal, away from the centre
        air.impulses().explosion(1.5, 70 + PlayerPhysics.EYE, .5, 1.2, 1.22, 0); air.impulses().apply();
        assertTrue(air.vx() < 0);
        assertEquals(0, air.vy(), 1e-9);
    }

    @Test
    void solidTerrainBetweenTheCentreAndTheBodyShieldsItFully() {
        world.fill(new Box(new Cell(2, 60, -3), new Cell(2, 80, 3)), "minecraft:stone");
        assertEquals(0, Impulses.seen(air, 3.5, 70.9, .5), EPS);
        air.impulses().explosion(3.5, 70.9, .5, 4, 1, 0); air.impulses().apply();
        assertEquals(0, air.vx(), EPS);
    }

    @Test
    void openAirShowsTheWholeBodyAndAHalfCoverShowsPartOfIt() {
        assertEquals(1, Impulses.seen(air, 3.5, 70.9, .5), EPS);
        world.set(new Cell(2, 70, 0), "minecraft:stone_slab[type=bottom]");
        double part = Impulses.seen(air, 3.5, 70, .5);
        assertTrue(part > 0 && part < 1, "seen " + part);
    }

    @Test
    void aWindBurstUnderTheFeetLiftsAndForgivesTheFallAboveWhereItWasPopped() {
        PlayerPhysics p = standing();
        p.impulses().windBurst(.5, 64.5, .5); p.impulses().apply();
        assertTrue(p.vy() > 0);
        for (int i = 0; i < 200 && !(p.onGround() && i > 3); i++) p.tick(Controls.STOP);
        assertEquals(0, p.fallTaken(), EPS);
    }

    @Test
    void anExplosionThatIsNotAWindBurstDoesNotForgiveTheFall() {
        PlayerPhysics p = new PlayerPhysics(terrain, .5, 80, .5);
        world.fill(new Box(new Cell(-3, 63, -3), new Cell(3, 63, 3)), "minecraft:stone");
        p.impulses().explosion(.5, 80.5, .5, 1.2, 1.22, 0); p.impulses().apply();
        for (int i = 0; i < 200 && !(p.onGround() && i > 3); i++) p.tick(Controls.STOP);
        assertTrue(p.fallTaken() > 0);
    }

    @Test
    void aLungePushesAlongTheLevelPartOfTheLookByItsLevel() {
        for (int level = 1; level <= 3; level++) {
            PlayerPhysics p = standing();
            p.impulses().lunge(level);
            p.impulses().apply();
            assertEquals(0.458f + 0.458f * (level - 1), p.vz(), 1e-7); // yaw 0 faces +z
            assertEquals(0, p.vx(), EPS);
            assertEquals(0, p.vy(), EPS);
        }
    }

    @Test
    void aHungryOrGlidingBodyDoesNotLunge() {
        PlayerPhysics hungry = standing();
        hungry.food(6);
        hungry.impulses().lunge(3);
        hungry.impulses().apply();
        assertEquals(0, hungry.vz(), EPS);
    }

    @Test
    void aSmashStopsTheFallAndForgivesIt() {
        air.velocity(.2, -1, .3);
        air.fallDistance(5);
        air.impulses().smash();
        air.impulses().apply();
        assertEquals((double) 0.01f, air.vy(), EPS);
        assertEquals(.2, air.vx(), EPS);
        assertEquals(.3, air.vz(), EPS);
        assertEquals(0, air.fallDistance(), EPS);
    }

    @Test
    void aBlowAfterAShortDropIsNotASmash() {
        air.velocity(0, -.4, 0);
        air.fallDistance(1.5);
        air.impulses().smash();
        air.impulses().apply();
        assertEquals(-.4, air.vy(), EPS);
        assertEquals(1.5, air.fallDistance(), EPS);
    }

    @Test
    void pushesQueueAndApplyInOrderOnTheNextTick() {
        PlayerPhysics p = standing();
        p.impulses().knockback(.4, 1, 0, 0);
        assertEquals(0, p.vx(), EPS); // not yet
        p.impulses().knockback(.4, 1, 0, 0);
        p.impulses().apply();
        assertEquals(-.4 / 2 - .4, p.vx(), EPS); // the second lands on the halved first
    }
}
