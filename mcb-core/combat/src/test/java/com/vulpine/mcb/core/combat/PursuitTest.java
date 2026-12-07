package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals.Effect;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Pursuit: can the bot close on its target (pure rules over the gap's history); time is in ticks. */
class PursuitTest {
    private static final int LOOK = 60; // ticks between two looks of the attack job (one fight step of a player)
    private static final Point ORIGIN = new Point(0, 64, 0);
    private static final double EPS = 1e-9;

    private static Effect effect(String name, int amplifier) {
        return new Effect("minecraft:" + name, amplifier, 600);
    }

    private static Effect effect(String name) {
        return effect(name, 0);
    }

    private static Point at(double x) {
        return new Point(x, 64, 0);
    }

    /** A pursuit that has looked at each gap in turn (blocks), {@code step} ticks apart, the foe on the x axis ahead of the bot. */
    private static Pursuit chase(int step, String uuid, double... gaps) {
        Pursuit run = new Pursuit();
        for (int i = 0; i < gaps.length; i++) run.observe(uuid, (long) i * step, ORIGIN, at(gaps[i]));
        return run;
    }

    private static Pursuit chase(double... gaps) {
        return chase(LOOK, "u-foe", gaps);
    }

    @Test
    void theBotsOwnSpeedIsASprintScaledByItsSpeedAndSlownessEffects() {
        assertEquals(Pursuit.SPRINT_SPEED, Pursuit.ownSpeed(List.of()), EPS);
        assertEquals(Pursuit.SPRINT_SPEED * 0.85, Pursuit.ownSpeed(List.of(effect("slowness"))), EPS);
        assertEquals(Pursuit.SPRINT_SPEED * 0.70, Pursuit.ownSpeed(List.of(effect("slowness", 1))), EPS);
        assertEquals(Pursuit.SPRINT_SPEED * 1.2, Pursuit.ownSpeed(List.of(effect("speed"))), EPS);
        assertEquals(Pursuit.SPRINT_SPEED * 1.2 * 0.85, Pursuit.ownSpeed(List.of(effect("speed"), effect("slowness"))), EPS);
    }

    @Test
    void aDeepSlownessStopsTheBotAndOtherEffectsAreIgnored() {
        assertEquals(0.0, Pursuit.ownSpeed(List.of(effect("slowness", 7))), EPS);
        assertEquals(Pursuit.SPRINT_SPEED, Pursuit.ownSpeed(List.of(effect("strength"))), EPS);
    }

    @Test
    void aTargetTheBotIsGainingOnCanBeClosedOn() {
        Pursuit run = chase(20.0, 14.0, 8.0);
        assertEquals(6.0 / (LOOK / 20.0), run.closingRate(), EPS);
        assertFalse(run.cannotClose(Pursuit.SPRINT_SPEED));
    }

    @Test
    void aKiterHoldingTheGapCannotBeClosedOn() {
        // live series 20261124T164259Z: the gap stayed 5 to 6 blocks for a whole 200-tick fight, no hit landing
        Pursuit run = chase(6.0, 6.0);
        assertEquals(0.0, run.closingRate(), EPS);
        assertTrue(run.cannotClose(Pursuit.SPRINT_SPEED));
    }

    @Test
    void aTargetInReachIsNeverAKiterHoweverTheGapMoves() {
        Pursuit run = chase(Pursuit.REACH_BAND - 0.5, Pursuit.REACH_BAND - 0.5);
        assertFalse(run.cannotClose(Pursuit.SPRINT_SPEED));
    }

    @Test
    void oneLookOrAShortSpanProvesNothing() {
        assertFalse(chase(12.0).cannotClose(Pursuit.SPRINT_SPEED));
        assertNull(chase(12.0).closingRate());
        Pursuit quick = chase(Pursuit.MIN_SPAN_TICKS - 1, "u-foe", 12.0, 12.0);
        assertNull(quick.closingRate());
        assertFalse(quick.cannotClose(Pursuit.SPRINT_SPEED));
        assertTrue(chase(Pursuit.MIN_SPAN_TICKS, "u-foe", 12.0, 12.0).cannotClose(Pursuit.SPRINT_SPEED));
    }

    private static Pursuit looked() {
        Pursuit run = new Pursuit();
        run.observe("u", 0, ORIGIN, at(10.0));
        run.observe("u", 20, at(4.0), at(15.6)); // gap 10 to 11.6
        return run;
    }

    @Test
    void aSlowedBotBehindARunnerIsKnownToFallShortAtOnce() {
        Pursuit run = looked();
        assertNull(run.closingRate());
        assertEquals(5.6, run.foeSpeed(), 1e-6);
        assertTrue(run.cannotClose(Pursuit.ownSpeed(List.of(effect("slowness")))));
        assertFalse(looked().cannotClose(Pursuit.SPRINT_SPEED + 1.0));
    }

    @Test
    void aFoeRunningTowardTheBotIsClosedOnWhateverTheSpeeds() {
        Pursuit run = new Pursuit();
        run.observe("u", 0, ORIGIN, at(20.0));
        run.observe("u", 20, ORIGIN, at(14.4));
        assertFalse(run.cannotClose(Pursuit.ownSpeed(List.of(effect("slowness", 2)))));
    }

    @Test
    void theVerdictHasABandSoItDoesNotFlipEachLook() {
        Pursuit run = new Pursuit();
        for (int i = 0; i < 3; i++) run.observe("u", (long) i * LOOK, ORIGIN, at(20.0));
        assertTrue(run.cannotClose(Pursuit.SPRINT_SPEED));
        run.observe("u", 3L * LOOK, ORIGIN, at(17.0));
        double gained = run.closingRate();
        assertTrue(Pursuit.MIN_CLOSING < gained && gained < Pursuit.RESUME_CLOSING);
        assertTrue(run.cannotClose(Pursuit.SPRINT_SPEED));
        run.observe("u", 4L * LOOK, ORIGIN, at(6.0));
        assertTrue(run.closingRate() >= Pursuit.RESUME_CLOSING);
        assertFalse(run.cannotClose(Pursuit.SPRINT_SPEED));
    }

    @Test
    void anotherTargetStartsAFreshHistory() {
        Pursuit run = chase(LOOK, "a", 6.0, 6.0);
        assertTrue(run.cannotClose(Pursuit.SPRINT_SPEED));
        run.observe("b", 2L * LOOK, ORIGIN, at(6.0));
        assertEquals("b", run.uuid());
        assertNull(run.closingRate());
        assertFalse(run.cannotClose(Pursuit.SPRINT_SPEED));
    }

    @Test
    void aLookNoLaterThanTheLastIsIgnored() {
        Pursuit run = chase(20.0, 14.0);
        run.observe("u-foe", LOOK, ORIGIN, at(30.0));
        run.observe("u-foe", 0, ORIGIN, at(30.0));
        assertEquals(6.0 / (LOOK / 20.0), run.closingRate(), EPS);
    }

    @Test
    void oldLooksAgeOutOfTheWindow() {
        Pursuit run = chase(30.0, 30.0, 30.0, 12.0, 2.0);
        assertTrue(run.span() <= Pursuit.WINDOW_TICKS);
        assertTrue(run.closingRate() > Pursuit.RESUME_CLOSING);
    }

    @Test
    void aBlockedTargetIsRememberedForAWhileThenGivenAnotherTry() {
        Pursuit run = new Pursuit();
        assertEquals(Set.of(), run.blocked(0));
        run.block("u-ann", 100);
        assertEquals(Set.of("u-ann"), run.blocked(100));
        assertEquals(Set.of("u-ann"), run.blocked(100 + Pursuit.BLOCK_TICKS - 1));
        assertEquals(Set.of(), run.blocked(100 + Pursuit.BLOCK_TICKS));
        run.block("u-ann", 100);
        run.block("u-bob", 150);
        assertEquals(Set.of("u-ann", "u-bob"), run.blocked(150));
        run.clearBlock("u-ann");
        assertEquals(Set.of("u-bob"), run.blocked(150));
    }
}
