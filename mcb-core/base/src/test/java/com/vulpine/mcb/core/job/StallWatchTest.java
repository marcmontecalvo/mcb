package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.job.StallWatch.Kind;
import com.vulpine.mcb.core.job.StallWatch.Verdict;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Cases 1-5 are tests/test_progress_watch.py at 20 ticks per second; the rest cover the port. */
class StallWatchTest {
    private static final Cell FAR = new Cell(40, 64, 0);
    private static final Cell FARTHER = new Cell(90, 64, 0);
    private static final Cell HOLE = new Cell(1, 63, 0);

    /** The Python Walker: goTo fails (or succeeds) after moving dx blocks over `took` ticks. */
    private static final class Walker {
        final StallWatch watch = new StallWatch();
        long tick;
        double x;
        final double dx;
        final long took;
        final boolean ok;

        Walker(double dx, long took, boolean ok) { this.dx = dx; this.took = took; this.ok = ok; }

        Verdict goTo(Cell target) {
            long start = tick;
            Pose before = pose();
            tick += took;
            x += dx;
            return watch.check(tick, StallWatch.WALK, target, ok, start, before, pose());
        }

        Pose pose() { return new Pose(x, 64.0, 0.0, 0f, 0f, true); }
    }

    private static List<String> kinds(StallWatch w) {
        return w.longStops().stream().map(StallWatch.LongStop::kind).toList();
    }

    @Test
    void aLongFailedWalkIsNotProgressJustBecauseTheFeetMoved() {
        Walker w = new Walker(19.0, 634, false);
        Verdict v = w.goTo(FAR);
        assertEquals(Kind.STALL, v.kind());
        assertEquals(List.of("stall"), kinds(w.watch));
        assertEquals(StallWatch.WALK, w.watch.longStops().get(0).op());
    }

    @Test
    void failedLongWalksInARowStopTheRunInsteadOfHidingAsSlowOps() {
        Walker w = new Walker(3.0, 600, false);
        Verdict last = null;
        for (int i = 0; i < 10 && (last == null || last.kind() != Kind.STOP); i++) last = w.goTo(FARTHER);
        assertEquals(Kind.STOP, last.kind());
        assertTrue(last.stopReason().startsWith("no progress for 3 consecutive 5s windows"), last.stopReason());
    }

    @Test
    void waitingForWorkIsNoStallAndNoDeath() {
        Walker w = new Walker(0, 1, false);
        w.watch.progress(0, w.pose());
        for (; w.tick < 3000; w.tick++) w.watch.waited();
        assertEquals(Kind.IDLE, w.goTo(FAR).kind());
        assertEquals(List.of(), w.watch.stalls());
        for (int i = 0; i < StallWatch.STALL_TICKS; i++, w.tick++) w.watch.waited(); // between two tries that fail
        assertEquals(Kind.STALL, w.goTo(FAR).kind());
    }

    /**
     * A block that does not go in says nothing of the body: with nothing else to do it waits and tries again. A bot of the tower that could not put up an
     * armor stand was sent off for "209 s without movement", and the crew had one bot less for each such block (live, January 1).
     */
    @Test
    void whoWaitsBetweenTwoTriesAtOneBlockIsNotDead() {
        Walker w = new Walker(0, 1, false);
        w.watch.progress(0, w.pose());
        for (int round = 0; round < 5; round++) {
            assertEquals(Kind.IDLE, w.watch.check(++w.tick, "furnish", FAR, false, w.tick - 1, w.pose(), w.pose()).kind());
            for (int i = 0; i < 1_000; i++, w.tick++) w.watch.waited();
        }
        assertEquals(List.of(), w.watch.stalls());
    }

    @Test
    void aQuickFailedWalkThatGotNearerIsProgress() {
        Walker w = new Walker(3.0, 40, false);
        for (int i = 0; i < 5; i++) assertEquals(Kind.PROGRESS, w.goTo(FARTHER).kind());
        assertEquals(List.of(), w.watch.stalls());
    }

    @Test
    void aSuccessfulSlowWalkIsStillARecoveredSlowOp() {
        Walker w = new Walker(19.0, 634, true);
        assertEquals(Kind.PROGRESS, w.goTo(FAR).kind());
        assertEquals(List.of("slow_op"), kinds(w.watch));
        assertEquals(List.of(), w.watch.stalls());
    }

    @Test
    void aFailedWalkThatMovedAwayIsNotProgress() {
        Walker w = new Walker(-3.0, 20, false);
        assertEquals(Kind.IDLE, w.goTo(FAR).kind());
        w.tick += 120;
        assertEquals(Kind.STALL, w.goTo(FAR).kind());
        assertEquals(1, w.watch.stalls().size());
    }

    // ---- behaviour of the port beyond the Python cases

    private static final Pose AT = new Pose(0.5, 64, 0.5, 0, 0, true);

    @Test
    void aSuccessfulOpIsProgressAndResetsTheClock() {
        StallWatch w = new StallWatch();
        assertEquals(Kind.PROGRESS, w.check(10, "placeBlock", HOLE, true, 0, AT, AT).kind());
        assertEquals(Kind.IDLE, w.check(110, "placeBlock", HOLE, false, 100, AT, AT).kind());
        assertEquals(Kind.STALL, w.check(111, "placeBlock", HOLE, false, 110, AT, AT).kind());
    }

    @Test
    void theClockStartsWhenTheFirstOpStarted() {
        StallWatch w = new StallWatch();
        // 101 ticks since the op began: a stall although the watch never saw an earlier op
        Verdict v = w.check(101, "breakBlock", HOLE, false, 0, AT, AT);
        assertEquals(Kind.STALL, v.kind());
        assertEquals(101, v.idleTicks());
    }

    @Test
    void feetMovingIsProgressForANonWalkOp() {
        StallWatch w = new StallWatch();
        Pose moved = new Pose(1.5, 64, 0.5, 0, 0, true);
        assertEquals(Kind.PROGRESS, w.check(200, "breakBlock", HOLE, false, 0, AT, moved).kind());
    }

    @Test
    void aStallMayBeRecoveredWhileTheStreakIsShort() {
        StallWatch w = new StallWatch();
        Verdict v = w.check(150, "breakBlock", HOLE, false, 0, AT, AT);
        assertTrue(v.mayRecover());
        assertNull(v.stopReason());
        assertEquals("pending", w.stalls().get(0).recovery());
        w.recovered(160, AT);
        assertEquals("succeeded", w.stalls().get(0).recovery());
        assertEquals("succeeded", w.longStops().get(0).recovery());
        // recovery is progress: the window starts again
        assertEquals(Kind.IDLE, w.check(255, "breakBlock", HOLE, false, 250, AT, AT).kind());
    }

    @Test
    void aFailedRecoveryIsRecorded() {
        StallWatch w = new StallWatch();
        w.check(150, "breakBlock", HOLE, false, 0, AT, AT);
        w.recoveryFailed();
        assertEquals("failed", w.stalls().get(0).recovery());
    }

    @Test
    void aStallWithoutATargetCannotBeRecovered() {
        StallWatch w = new StallWatch();
        Verdict v = w.check(150, "eat", null, false, 0, AT, AT);
        assertEquals(Kind.STALL, v.kind());
        assertFalse(v.mayRecover());
        assertEquals("not_tried", w.stalls().get(0).recovery());
    }

    @Test
    void standingStillThirtySecondsIsDeadUnlessRecovered() {
        StallWatch w = new StallWatch();
        Verdict v = w.check(600, "breakBlock", HOLE, false, 0, AT, AT);
        assertEquals(Kind.STALL, v.kind());
        assertTrue(v.mayRecover());
        assertNotNull(v.stopReason());
        assertTrue(v.stopReason().startsWith("dead: 30s without movement"), v.stopReason());
        assertTrue(v.stops(false));
        assertFalse(v.stops(true));
    }

    @Test
    void aDeadStallThatCannotBeRecoveredStops() {
        StallWatch w = new StallWatch();
        Verdict v = w.check(600, "eat", null, false, 0, AT, AT);
        assertEquals(Kind.STOP, v.kind());
        assertTrue(v.stopReason().startsWith("dead:"));
    }

    @Test
    void stallsAtOneSpotWithDifferentTargetsEndTrapped() {
        StallWatch w = new StallWatch();
        long t = 0;
        Verdict v = null;
        for (int i = 0; i < 4; i++) {
            v = w.check(t + 101, StallWatch.WALK, new Cell(10 + i, 64, 0), false, t, AT, AT);
            t += 101;
        }
        assertTrue(v.stopReason().startsWith("trapped: 4 stalls in a row"), v.stopReason());
    }

    /** The stop says what the failing op said: "during goTo x" alone hid half an hour of boxed_in walks. */
    @Test
    void aStopNamesWhyTheLastOpFailed() {
        StallWatch w = new StallWatch();
        Cell furnace = new Cell(10, 64, 0);
        Verdict v = null;
        for (long t = 0; v == null || v.kind() != Kind.STOP; t += 101)
            v = w.check(t + 101, StallWatch.WALK, furnace, false, false, "unreachable", t, AT, AT);
        assertTrue(v.stopReason().endsWith("during goTo 10,64,0: unreachable"), v.stopReason());
        StallWatch trapped = new StallWatch();
        for (int i = 0; i < 4; i++)
            v = trapped.check(i * 101L + 101, StallWatch.WALK, new Cell(10 + i, 64, 0), false, false, "boxed_in", i * 101L, AT, AT);
        assertTrue(v.stopReason().endsWith("(last: goTo 13,64,0: boxed_in)"), v.stopReason());
        assertTrue(new StallWatch().check(600, "eat", null, false, false, null, 0, AT, AT).stopReason().endsWith("during eat -"));
    }

    @Test
    void refusedBreaksAtOneSpotAreNotATrap() {
        StallWatch w = new StallWatch();
        long t = 0;
        for (int i = 0; i < 6; i++) {
            Verdict v = w.check(t + 101, "breakBlock", new Cell(10 + i, 64, 0), false, t, AT, AT);
            assertNull(v.stopReason());
            t += 101;
        }
    }

    @Test
    void progressBetweenStallsClearsTheStreak() {
        StallWatch w = new StallWatch();
        w.check(101, "breakBlock", HOLE, false, 0, AT, AT);
        w.check(202, "breakBlock", HOLE, false, 101, AT, AT);
        w.progress(210, AT);
        Verdict v = w.check(311, "breakBlock", HOLE, false, 210, AT, AT);
        assertEquals(1, v.streak());
    }

    @Test
    void resetForgetsTheStreakButNotTheSpot() {
        StallWatch w = new StallWatch();
        w.check(101, "breakBlock", HOLE, false, 0, AT, AT);
        w.check(202, "breakBlock", HOLE, false, 101, AT, AT);
        w.reset(202);
        assertEquals(Kind.IDLE, w.check(300, "breakBlock", HOLE, false, 250, AT, AT).kind());
        assertEquals(1, w.check(303, "breakBlock", HOLE, false, 300, AT, AT).streak());
    }

    @Test
    void aResetBeforeTheFirstOpStartsNoClock() {
        StallWatch w = new StallWatch();
        w.reset(50);
        assertEquals(Kind.IDLE, w.check(300, "breakBlock", HOLE, false, 250, AT, AT).kind());
    }

    // ---- a hindered walk (another body, another job's cells or the clock cut it short) is no evidence ----

    @Test
    void hinderedWalksFromOneSpotAreNeitherATrapNorAStreak() {
        StallWatch w = new StallWatch();
        long t = 0;
        for (int i = 0; i < 8; i++) {
            Verdict v = w.check(t + 101, StallWatch.WALK, FAR, false, true, t, AT, AT);
            assertEquals(Kind.IDLE, v.kind(), "walk " + i);
            assertNull(v.stopReason());
            t += 101;
        }
        assertEquals(List.of(), w.stalls(), "a hindered walk is no stall");
    }

    @Test
    void aLongHinderedWalkIsNotDead() {
        StallWatch w = new StallWatch();
        Verdict v = w.check(StallWatch.DEAD_TICKS,StallWatch.WALK, FAR, false, true, 0, AT, AT);
        assertNull(v.stopReason());
        assertEquals(Kind.IDLE, v.kind());
    }

    @Test
    void aHinderedWalkDoesNotFeedTheStallsOfWalksThatFailForGood() {
        StallWatch w = new StallWatch();
        long t = 0;
        // Two refused walks, then a run of hindered ones: the trap needs four refused walks in a row, not four of any.
        for (int i = 0; i < 2; i++) {
            w.check(t + 101, StallWatch.WALK, new Cell(10 + i, 64, 0), false, t, AT, AT);
            t += 101;
        }
        for (int i = 0; i < 4; i++) {
            Verdict v = w.check(t + 101, StallWatch.WALK, new Cell(20 + i, 64, 0), false, true, t, AT, AT);
            assertNull(v.stopReason());
            t += 101;
        }
        assertEquals(2, w.stalls().size());
    }

    @Test
    void aBodyStuckForGoodIsStillEndedAfterHinderedWalks() {
        StallWatch w = new StallWatch();
        long t = 0;
        for (int i = 0; i < 3; i++) {
            w.check(t + 101, StallWatch.WALK, FAR, false, true, t, AT, AT);
            t += 101;
        }
        Verdict v = null;
        for (int i = 0; i < 4; i++) {
            v = w.check(t + 101, StallWatch.WALK, new Cell(10 + i, 64, 0), false, t, AT, AT);
            t += 101;
        }
        assertTrue(v.stops(false));
        assertTrue(v.stopReason().startsWith("trapped: 4 stalls in a row"), v.stopReason());
    }

    @Test
    void aHinderedWalkThatGotNearerStillCountsAsProgress() {
        Verdict v = new StallWatch().check(40, StallWatch.WALK, FARTHER, false, true, 0, AT, new Pose(3.5, 64.0, 0.5, 0f, 0f, true));
        assertEquals(Kind.PROGRESS, v.kind());
    }

    @Test
    void longStopRecordsCarryWhereAndHowLong() {
        StallWatch w = new StallWatch();
        w.check(150, "breakBlock", HOLE, false, 0, AT, AT);
        StallWatch.LongStop s = w.longStops().get(0);
        assertEquals("stall", s.kind());
        assertEquals(HOLE, s.target());
        assertEquals(new Cell(0, 64, 0), s.at());
        assertEquals(150, s.ticks());
        assertFalse(s.ok());
    }
}
