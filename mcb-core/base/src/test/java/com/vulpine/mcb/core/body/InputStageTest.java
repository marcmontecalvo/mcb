package com.vulpine.mcb.core.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class InputStageTest {
    /** Vanilla scales the keys in float: a held amount times the .98f key scale. */
    private static double keyed(double held) {
        return (float) held * .98f;
    }

    private static InputStage.State walk(double forward, double strafe) {
        return new InputStage.State(forward, strafe, false, false, false, false, false, .3, 20, false, false,
                false, false, false, false);
    }

    private static InputStage.State with(InputStage.State s, boolean sneak, boolean crawling, boolean using, int swift) {
        return new InputStage.State(s.forward(), s.strafe(), sneak, s.sprintHeld(), crawling, using, false, InputStage.sneakSpeed(swift), s.food(),
                false, false, false, false, s.sprinting(), s.wallHit());
    }

    /**
     * A player's jump key is down for as long as it is held: a body that falls onto a ladder climbs it on the tick it
     * arrives (recording chain-water-ladder-out, tick 34). Only a jump from dry ground is a single press.
     */
    @Test
    void theJumpKeyStaysDownExceptForAJumpFromDryGround() {
        assertTrue(InputStage.holdsJump(false, false, false, false), "in mid air");
        assertTrue(InputStage.holdsJump(true, true, false, false), "in water");
        assertTrue(InputStage.holdsJump(true, false, true, false), "in lava");
        assertTrue(InputStage.holdsJump(true, false, false, true), "on a ladder");
        assertFalse(InputStage.holdsJump(true, false, false, false), "on dry ground");
    }

    /** LocalPlayer.aiStep: only a fresh press in the air asks for the wings; a key still down from the jump does not. */
    @Test
    void aFreshJumpPressInMidAirOpensTheWings() {
        assertTrue(InputStage.opensWings(true, false, false, false), "pressed in mid air");
        assertFalse(InputStage.opensWings(true, true, false, false), "still held from the jump");
        assertFalse(InputStage.opensWings(false, false, false, false), "no key");
        assertFalse(InputStage.opensWings(true, false, true, false), "on the ground it jumps");
        assertFalse(InputStage.opensWings(true, false, false, true), "on a ladder it climbs");
    }

    @Test
    void aStraightWalkIsTheKeyScale() {
        assertEquals(keyed(1), InputStage.apply(walk(1, 0)).forward(), 1e-9);
    }

    @Test
    void aPartialKeyKeepsItsSizeSoABrakingBodyCanSlowDown() {
        assertEquals(keyed(.3), InputStage.apply(walk(.3, 0)).forward(), 1e-9);
    }

    @Test
    void eatingDrawingAndBlockingScaleTheKeysByAFifth() {
        assertEquals(keyed(.2), InputStage.apply(with(walk(1, 0), false, false, true, 0)).forward(), 1e-9);
    }

    @Test
    void sneakingAndCrawlingScaleByTheSneakingSpeed() {
        assertEquals(keyed(.3), InputStage.apply(with(walk(1, 0), true, false, false, 0)).forward(), 1e-9);
        assertEquals(keyed(.3), InputStage.apply(with(walk(1, 0), false, true, false, 0)).forward(), 1e-9);
    }

    @Test
    void swiftSneakRaisesTheSneakSpeedByFifteenHundredthsPerLevelUpToFullSpeed() {
        assertEquals(keyed(.75), InputStage.apply(with(walk(1, 0), true, false, false, 3)).forward(), 1e-9);
        assertEquals(.3, InputStage.sneakSpeed(0), 1e-9);
        // The enchantment adds a float per level to the double attribute, as vanilla does.
        assertEquals(.3 + .15f * 2, InputStage.sneakSpeed(2), 1e-9);
        assertEquals(1, InputStage.sneakSpeed(5), 1e-9);
    }

    @Test
    void aSneakingDiagonalIsNotSlowerThanTheLengthOfItsParts() {
        var d = InputStage.apply(with(walk(1, 1), true, false, false, 0));
        double speed = Math.hypot(d.forward(), d.strafe());
        assertEquals(.98 * .3 * Math.sqrt(2), speed, 1e-9);
        assertEquals(d.forward(), d.strafe(), 1e-9);
    }

    @Test
    void sprintNeedsFoodAForwardPressAndNoUseOrSlowing() {
        var held = new InputStage.State(1, 0, false, true, false, false, false, .3, 20, false, false, false, false, false, false);
        assertTrue(InputStage.apply(held).sprint());
        assertFalse(InputStage.apply(new InputStage.State(1, 0, false, true, false, false, false, .3, 6, false, false, false, false, false, false)).sprint());
        assertFalse(InputStage.apply(new InputStage.State(1, 0, false, true, false, true, false, .3, 20, false, false, false, false, false, false)).sprint());
        assertFalse(InputStage.apply(new InputStage.State(1, 0, true, true, false, false, false, .3, 20, false, false, false, false, false, false)).sprint());
        assertFalse(InputStage.apply(new InputStage.State(1, 0, false, true, false, false, false, .3, 20, true, false, false, false, false, false)).sprint());
    }

    @Test
    void aSwimmingBodyKeepsItsSprintAtTheSurfaceAndAgainstABank() {
        var swim = new InputStage.State(1, 0, false, true, false, false, false, .3, 20, false, false, true, false, true, true, true);
        assertTrue(InputStage.apply(swim).sprint(), "a sprint begun under water goes on at the surface and at a wall");
        var out = new InputStage.State(1, 0, false, true, false, false, false, .3, 20, false, false, false, false, true, false, true);
        assertFalse(InputStage.apply(out).sprint(), "out of the water it is a plain sprint again");
    }

    @Test
    void aSprintEndsOnAWallHungerOrWadingButSurvivesUnderwater() {
        var on = new InputStage.State(1, 0, false, true, false, false, false, .3, 20, false, false, false, false, true, false);
        assertTrue(InputStage.apply(on).sprint());
        assertFalse(InputStage.apply(new InputStage.State(1, 0, false, true, false, false, false, .3, 20, false, false, false, false, true, true)).sprint());
        assertFalse(InputStage.apply(new InputStage.State(1, 0, false, true, false, false, false, .3, 5, false, false, false, false, true, false)).sprint());
        assertFalse(InputStage.apply(new InputStage.State(1, 0, false, true, false, false, false, .3, 20, false, false, true, false, true, false)).sprint());
        assertTrue(InputStage.apply(new InputStage.State(1, 0, false, true, false, false, false, .3, 20, false, false, true, true, true, false)).sprint());
    }

    @Test
    void aBodyThatRidesIsNotSlowedByUseAndNeedsNoFood() {
        var s = new InputStage.State(1, 0, false, true, false, true, true, 0, 0, false, false, false, false, false, false);
        assertEquals(keyed(1), InputStage.apply(s).forward(), 1e-9);
    }

    @Test
    void aBodyFedThroughTheServerKeepsTheKeyScaleOnce() {
        // LivingEntity.applyInput scales xxa and zza by 0.98 again on the server, where a body (no client) gets its keys:
        // the stage feeds the pack the keys the server will scale back, so the move vector the body moves by is the
        // stage's own (live walk: 0.98 times too slow when the stage fed its result straight in).
        var result = InputStage.apply(walk(1, 0));
        var fed = InputStage.beforeServerScale(result);
        assertEquals(1.0, fed.forward(), 1e-9);
        assertEquals(result.forward(), fed.forward() * InputStage.KEY, 1e-9);
        var diagonal = InputStage.beforeServerScale(InputStage.apply(walk(1, 1)));
        assertEquals(InputStage.apply(walk(1, 1)).strafe(), diagonal.strafe() * InputStage.KEY, 1e-9);
        assertEquals(result.sprint(), fed.sprint());
    }

    /** The game's UseEffects of the held item: a spear held out for its charge neither slows the keys nor stops a sprint. */
    @Test
    void aSpearHeldOutRunsAtFullSprint() {
        var spear = new InputStage.Use(1, true);
        var from = held(spear, false);
        assertEquals(InputStage.KEY, InputStage.apply(from).forward(), 1e-6);
        assertTrue(InputStage.apply(from).sprint(), "it starts a sprint");
        assertTrue(InputStage.apply(held(spear, true)).sprint(), "it keeps one");
        assertFalse(InputStage.apply(held(InputStage.Use.SLOW, true)).sprint(), "a drawn bow ends one");
        assertEquals(InputStage.KEY * InputStage.USING, InputStage.apply(held(InputStage.Use.SLOW, false)).forward(), 1e-6);
        assertFalse(InputStage.apply(held(new InputStage.Use(1, false), true)).sprint(), "an item may stop the sprint alone");
    }

    private static InputStage.State held(InputStage.Use use, boolean sprinting) {
        return new InputStage.State(1, 0, false, true, false, use, false, .3, 20, false, false, false, false, sprinting, false, false);
    }
}
