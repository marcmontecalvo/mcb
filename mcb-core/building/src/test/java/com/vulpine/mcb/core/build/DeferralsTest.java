package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/**
 * A stand that keeps failing for a cell is left alone longer each time (a body on a roof that misses from the same
 * spot again and again would otherwise come back to it every 400 ticks for ever); a change next to the cell or the
 * stand, or the cell being done, starts it over.
 */
class DeferralsTest {
    static final Cell CELL = new Cell(0, 70, 0);
    static final Cell STAND = new Cell(2, 69, 0);
    final Deferrals deferrals = new Deferrals();

    /** The first tick the pairing is tried again after an avoid at {@code tick}. */
    long lapse(long tick) {
        deferrals.avoid(CELL, STAND, tick);
        long t = tick;
        while (deferrals.avoided(CELL, STAND, t)) t++;
        return t - tick;
    }

    @Test
    void eachRepeatOfAFailedStandDoublesHowLongItIsLeftAlone() {
        assertEquals(400, lapse(0));
        assertEquals(1, deferrals.avoidRepeats(CELL, STAND));
        assertEquals(800, lapse(400));
        assertEquals(1600, lapse(1200));
        assertEquals(3200, lapse(2800));
        assertEquals(3200, lapse(6000), "capped");
        assertEquals(5, deferrals.avoidRepeats(CELL, STAND));
        assertEquals(0, deferrals.avoidRepeats(CELL, new Cell(-2, 69, 0)), "another stand has its own count");
    }

    /** Live tower, January 1: three armor stands that had no room were walked to 677 times, one after the other, and the job never came to rest. */
    @Test
    void whatFailsAgainAndAgainOnAWideSiteIsTriedLessAndLess() {
        for (boolean wide : new boolean[] {true, false}) {
            Deferrals deferrals = new Deferrals(() -> wide);
            long tick = 0, wait = 0;
            for (int i = 0; i < 9; i++) {
                for (int n = 0; n < Deferrals.TRIES; n++) deferrals.failed(CELL, "no_room", tick);
                long until = tick;
                while (deferrals.deferred(CELL, until)) until += 100;
                wait = until - tick;
                tick = until;
            }
            assertEquals(wide ? 8 * Deferrals.MAX_BACKOFF : Deferrals.MAX_BACKOFF, wait, "wide " + wide);
            deferrals.changed(CELL.offset(0, 1, 0));
            assertFalse(deferrals.deferred(CELL, tick), "and at once when something changes beside it");
        }
    }

    @Test
    void forgettingAnExpiredAvoidKeepsItsCount() {
        lapse(0);
        deferrals.prune(1000);
        assertEquals(1, deferrals.avoidRepeats(CELL, STAND));
        assertEquals(800, lapse(1000));
    }

    @Test
    void theCellDoneStartsItsStandsOver() {
        lapse(0);
        lapse(400);
        deferrals.done(CELL);
        assertEquals(0, deferrals.avoidRepeats(CELL, STAND));
        assertEquals(400, lapse(2000));
    }

    @Test
    void aChangeNextToTheCellOrTheStandStartsThePairingOver() {
        lapse(0);
        deferrals.changed(new Cell(9, 70, 9)); // far from both
        assertEquals(1, deferrals.avoidRepeats(CELL, STAND));
        deferrals.changed(STAND.offset(0, 0, 1)); // a block beside the stand
        assertEquals(0, deferrals.avoidRepeats(CELL, STAND));
        lapse(400);
        deferrals.changed(CELL.offset(0, 1, 0)); // a block above the cell gives a new face
        assertEquals(0, deferrals.avoidRepeats(CELL, STAND));
    }

    @Test
    void aHeldStandIsNoRepeat() {
        deferrals.hold(CELL, STAND);
        assertEquals(0, deferrals.avoidRepeats(CELL, STAND));
        assertTrue(deferrals.avoided(CELL, STAND, 1_000_000));
        deferrals.unhold(CELL, STAND);
        assertFalse(deferrals.avoided(CELL, STAND, 0));
    }

    /** The wait was made to grow for sites 170 blocks wide, and on a small house one bot took 18% longer for it (simulator, December 30). */
    @Test
    void onASmallSiteACellNobodyGetsToIsLookedAtOftenerBeforeTheWaitGrows() {
        Cell cell = new Cell(1, 65, 1);
        for (boolean wide : new boolean[] {false, true}) {
            Deferrals deferrals = new Deferrals(() -> wide);
            int often = wide ? Deferrals.STUCK : Deferrals.PATIENT;
            for (int i = 1; i <= often + 1; i++) {
                long tick = i * 10L * Deferrals.MAX_BACKOFF;
                deferrals.noStance(cell, tick);
                assertEquals(i > often, deferrals.deferred(cell, tick + Deferrals.NO_STANCE_TICKS + 1), "time " + i);
            }
        }
    }

    @Test
    void onlyStancelessIgnoresAStandBeingAvoidedButOnlyNoStanceDoesNot() {
        deferrals.noStance(CELL, 0);
        deferrals.avoid(new Cell(5, 70, 5), STAND, 0);
        assertTrue(deferrals.onlyStanceless(10));
        assertFalse(deferrals.onlyNoStance(10), "the job must not end while a stand is only waiting out its time");
        deferrals.failed(new Cell(7, 70, 7), "out_of_reach", 0);
        deferrals.failed(new Cell(7, 70, 7), "out_of_reach", 0);
        assertFalse(deferrals.onlyStanceless(10), "a failure comes back with time");
    }

    /** Live, 2026-12-29: a finished house waited for one book whose click failed at every try, set aside longer each time. */
    @Test
    void aCellSetAsideForTheSameFailureAgainAndAgainDoesNotKeepTheJobWaiting() {
        long tick = 0;
        for (int aside = 1; aside <= Deferrals.LAST_ASIDE; aside++) {
            assertTrue(aside == 1 || !deferrals.onlyNoStance(tick), "it is tried again: " + aside);
            for (int i = 0; i < Deferrals.TRIES; i++) deferrals.failed(CELL, "no_line_of_sight", tick);
            deferrals.avoid(CELL, STAND, tick);
            if (aside < Deferrals.LAST_ASIDE) {
                assertFalse(deferrals.onlyNoStance(tick + 1));
                assertFalse(deferrals.onlyStanceless(tick + 1));
                tick += Deferrals.MAX_BACKOFF;
                deferrals.active(tick);
                deferrals.avoid(CELL, STAND, tick);
            }
        }
        assertTrue(deferrals.onlyNoStance(tick + 1));
        assertTrue(deferrals.onlyStanceless(tick + 1));
        deferrals.failed(new Cell(7, 70, 7), "out_of_reach", tick);
        deferrals.failed(new Cell(7, 70, 7), "out_of_reach", tick);
        assertFalse(deferrals.onlyNoStance(tick + 1), "another cell still comes back");
    }

    /** An avoided stand of a cell no stance reaches anyway gives nothing back when its time is up. */
    @Test
    void anAvoidedStandOfAStancelessCellDoesNotKeepTheJobWaiting() {
        deferrals.noStance(CELL, 0);
        deferrals.avoid(CELL, STAND, 0);
        assertTrue(deferrals.onlyNoStance(10));
    }

    /** What a search named counts as a way to the cell only while it can come to something. */
    @Test
    void aStandCountsUntilItIsSpentAndTheBodysOwnOnlyWhileItWaitsOutAFailure() {
        Deferrals deferrals = new Deferrals();
        Cell cell = new Cell(0, 65, 0), stand = new Cell(1, 65, 0);
        assertTrue(deferrals.stanceAt(cell, stand, false, 1));
        assertFalse(deferrals.stanceAt(cell, stand, true, 1), "nothing was doable from where the body stands");
        deferrals.avoid(cell, stand, 1);
        assertTrue(deferrals.stanceAt(cell, stand, false, 2), "it comes back");
        assertTrue(deferrals.stanceAt(cell, stand, true, 2), "it comes back");
        deferrals.avoid(cell, stand, 2);
        assertTrue(deferrals.stanceAt(cell, stand, false, 3), "a second failure is not yet the end of it");
        deferrals.avoid(cell, stand, 3);
        assertFalse(deferrals.stanceAt(cell, stand, false, 4), "spent");
        assertFalse(deferrals.stanceAt(cell, stand, true, 4), "spent");
    }

    /** A stand the body actually walked to and missed from is no stance at once, without waiting for three tries. */
    @Test
    void aMissedStandIsNoStanceOnFirstMissUntilItsAvoidLapsesOrNearbyBlockChanges() {
        Deferrals deferrals = new Deferrals();
        Cell cell = new Cell(0, 65, 0), missed = new Cell(1, 65, 0), failedWalk = new Cell(-1, 65, 0);
        deferrals.missed(cell, missed, 1);
        assertFalse(deferrals.stanceAt(cell, missed, false, 2));
        assertFalse(deferrals.stanceAt(cell, missed, true, 2));
        deferrals.avoid(cell, failedWalk, 1);
        assertTrue(deferrals.stanceAt(cell, failedWalk, false, 2), "a failed walk still tries again after backoff");
        assertFalse(deferrals.stanceAt(cell, missed, false, Deferrals.AVOID_TICKS), "still avoided");
        assertTrue(deferrals.stanceAt(cell, missed, false, Deferrals.AVOID_TICKS + 1), "avoid lapsed");
        deferrals.missed(cell, missed, Deferrals.AVOID_TICKS + 1);
        deferrals.changed(cell.offset(1, 0, 0));
        assertTrue(deferrals.stanceAt(cell, missed, false, Deferrals.AVOID_TICKS + 2), "nearby change forgets the miss");
        deferrals.missed(cell, missed, Deferrals.AVOID_TICKS + 2);
        deferrals.done(cell);
        assertTrue(deferrals.stanceAt(cell, missed, false, Deferrals.AVOID_TICKS + 3), "done cell forgets the miss");
    }
}
