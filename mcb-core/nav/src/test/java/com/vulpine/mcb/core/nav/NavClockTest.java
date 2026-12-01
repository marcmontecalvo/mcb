package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

class NavClockTest {
    private static final Cell GOAL = new Cell(10, 64, 0);
    private static final Cell OTHER = new Cell(-10, 64, 0);

    private static Pose at(double x) {
        return new Pose(x, 64, 0.5, 0f, 0f, true);
    }

    private final NavClock clock = new NavClock();

    private String update(long tick, double x, double distance) {
        return clock.update(tick, at(x), GOAL, distance);
    }

    /** Runs ticks first..last with the body at x and the goal distance as given; returns the first stop code. */
    private String run(long first, long last, double x, double goalDistance) {
        for (long t = first; t <= last; t++) {
            String stop = update(t, x, goalDistance);
            if (!stop.isEmpty()) return stop + "@" + t;
        }
        return "";
    }

    /** A block back and forth every ten ticks: the stuck clock sees movement, the gain clock nothing. */
    private static double pacing(long tick) {
        return (tick / 10) % 2 == 0 ? 0.0 : 1.0;
    }

    @Test
    void aBodyThatNeverMovesIsStuckAfterTwoHundredTicks() {
        clock.start(0, at(0.5));
        assertEquals("", run(1, 199, 0.5, 10));
        assertEquals(GoToAction.STUCK, update(200, 0.5, 10));
    }

    @Test
    void movingHalfABlockFromTheAnchorIsProgressAndMovesTheAnchor() {
        clock.start(0, at(0.5));
        assertEquals("", run(1, 150, 0.5, 10));
        assertEquals("", update(151, 1.0, 10));
        // The anchor is now 1.0: standing there another 199 ticks is fine, the 200th is stuck.
        assertEquals("", run(152, 350, 1.0, 10));
        assertEquals(GoToAction.STUCK, update(351, 1.0, 10));
    }

    @Test
    void smallDriftBelowHalfABlockIsNotProgress() {
        clock.start(0, at(0.5));
        assertEquals("", run(1, 199, 0.8, 10));
        assertEquals(GoToAction.STUCK, update(200, 0.8, 10));
    }

    @Test
    void aReachedRoutePointOrConfirmedEditResetsTheStuckClock() {
        clock.start(0, at(0.5));
        assertEquals("", run(1, 150, 0.5, 10));
        clock.moved(150);
        assertEquals("", run(151, 349, 0.5, 10));
        assertEquals(GoToAction.STUCK, update(350, 0.5, 10));
    }

    @Test
    void aConfirmedEditKeepsAStillBodyAlive() {
        // Breaking a wall block moves nobody; each confirmed edit is progress.
        clock.start(0, at(0.5));
        for (long t = 100; t <= 1000; t += 100) {
            assertEquals("", run(t - 99, t, 0.5, 10 - t / 200.0));
            clock.moved(t);
        }
    }

    @Test
    void whileAPlanSearchesOrAStepEditsTheStuckClockDoesNotRun() {
        clock.start(0, at(0.5));
        clock.pauseStuck(true);
        assertEquals("", run(1, 500, 0.5, 10 - 0.0));
        clock.pauseStuck(false);
        // The clock restarts when it resumes, so a long search does not count against the body.
        assertEquals("", run(501, 699, 0.5, 10));
        assertEquals(GoToAction.STUCK, update(700, 0.5, 10));
    }

    @Test
    void aDetourThatKeepsMovingButGainsNothingEndsNoProgressAtTwelveHundred() {
        clock.start(0, at(0.0));
        String stop = "";
        for (long t = 1; t <= 1300 && stop.isEmpty(); t++) {
            stop = update(t, pacing(t), 10) + "@" + t;
            if (stop.startsWith("@")) stop = "";
        }
        assertEquals(GoToAction.NO_PROGRESS + "@1200", stop);
    }

    @Test
    void gettingAWholeBlockCloserRestartsTheGainClock() {
        clock.start(0, at(0.0));
        double goal = 10;
        for (long t = 1; t <= 3000; t++) {
            if (t % 600 == 0) goal -= 1.0;
            assertEquals("", update(t, pacing(t), goal), "tick " + t);
        }
    }

    @Test
    void lessThanABlockOfGainDoesNotCount() {
        clock.start(0, at(0.0));
        String stop = "";
        for (long t = 1; t <= 1300 && stop.isEmpty(); t++) stop = update(t, pacing(t), 10 - 0.9 * Math.min(1, t / 600.0));
        assertEquals(GoToAction.NO_PROGRESS, stop);
    }

    @Test
    void turningToAnotherCellAndBackIsNoGain() {
        // Two stands, the route's end flipping between them: each is as far as it ever was.
        clock.start(0, at(0.0));
        String stop = "";
        for (long t = 1; t <= 1300 && stop.isEmpty(); t++) {
            stop = clock.update(t, at(pacing(t)), (t / 50) % 2 == 0 ? GOAL : OTHER, 10 + (t % 7));
        }
        assertEquals(GoToAction.NO_PROGRESS, stop);
    }

    @Test
    void aWalkThatDoesNotKnowWhereItHeadsGainsNothing() {
        clock.start(0, at(0.0));
        String stop = "";
        long t = 0;
        while (stop.isEmpty()) stop = clock.update(++t, at(pacing(t)), null, 10 - t);
        assertEquals(GoToAction.NO_PROGRESS, stop);
        assertEquals(1200, t);
    }

    @Test
    void aGainTheDistanceDoesNotShowRestartsTheClock() {
        clock.start(0, at(0.0));
        for (long t = 1; t <= 3000; t++) {
            if (t % 1000 == 0) clock.gained(t);
            assertEquals("", update(t, pacing(t), 10), "tick " + t);
        }
    }

    @Test
    void startResetsBothClocks() {
        clock.start(0, at(0.5));
        assertEquals("", run(1, 199, 0.5, 10));
        clock.start(300, at(0.5));
        assertEquals("", run(301, 499, 0.5, 10));
        assertEquals(GoToAction.STUCK, update(500, 0.5, 10));
    }
}
