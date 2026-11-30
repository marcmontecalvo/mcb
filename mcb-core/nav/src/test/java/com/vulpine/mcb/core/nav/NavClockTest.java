package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Pose;
import org.junit.jupiter.api.Test;

class NavClockTest {
    private static Pose at(double x) {
        return new Pose(x, 64, 0.5, 0f, 0f, true);
    }

    private final NavClock clock = new NavClock();

    /** Runs ticks first..last with the body at x and the goal distance as given; returns the first stop code. */
    private String run(long first, long last, double x, double goalDistance) {
        for (long t = first; t <= last; t++) {
            String stop = clock.update(t, at(x), goalDistance);
            if (!stop.isEmpty()) return stop + "@" + t;
        }
        return "";
    }

    @Test
    void aBodyThatNeverMovesIsStuckAfterTwoHundredTicks() {
        clock.start(0, at(0.5), 10);
        assertEquals("", run(1, 199, 0.5, 10));
        assertEquals(GoToAction.STUCK, clock.update(200, at(0.5), 10));
    }

    @Test
    void movingHalfABlockFromTheAnchorIsProgressAndMovesTheAnchor() {
        clock.start(0, at(0.5), 10);
        assertEquals("", run(1, 150, 0.5, 10));
        assertEquals("", clock.update(151, at(1.0), 10));
        // The anchor is now 1.0: standing there another 199 ticks is fine, the 200th is stuck.
        assertEquals("", run(152, 350, 1.0, 10));
        assertEquals(GoToAction.STUCK, clock.update(351, at(1.0), 10));
    }

    @Test
    void smallDriftBelowHalfABlockIsNotProgress() {
        clock.start(0, at(0.5), 10);
        assertEquals("", run(1, 199, 0.8, 10));
        assertEquals(GoToAction.STUCK, clock.update(200, at(0.8), 10));
    }

    @Test
    void aReachedRoutePointOrConfirmedEditResetsTheStuckClock() {
        clock.start(0, at(0.5), 10);
        assertEquals("", run(1, 150, 0.5, 10));
        clock.moved(150);
        assertEquals("", run(151, 349, 0.5, 10));
        assertEquals(GoToAction.STUCK, clock.update(350, at(0.5), 10));
    }

    @Test
    void aConfirmedEditKeepsAStillBodyAlive() {
        // Breaking a wall block moves nobody; each confirmed edit is progress.
        clock.start(0, at(0.5), 10);
        for (long t = 100; t <= 1000; t += 100) {
            assertEquals("", run(t - 99, t, 0.5, 10 - t / 200.0));
            clock.moved(t);
        }
    }

    @Test
    void whileAPlanSearchesOrAStepEditsTheStuckClockDoesNotRun() {
        clock.start(0, at(0.5), 10);
        clock.pauseStuck(true);
        assertEquals("", run(1, 500, 0.5, 10 - 0.0));
        clock.pauseStuck(false);
        // The clock restarts when it resumes, so a long search does not count against the body.
        assertEquals("", run(501, 699, 0.5, 10));
        assertEquals(GoToAction.STUCK, clock.update(700, at(0.5), 10));
    }

    @Test
    void aDetourThatKeepsMovingButGainsNothingEndsNoProgressAtTwelveHundred() {
        clock.start(0, at(0.0), 10);
        String stop = "";
        for (long t = 1; t <= 1300 && stop.isEmpty(); t++) {
            // Walking back and forth a block each way: progress every few ticks, goal never nearer.
            double x = (t / 10) % 2 == 0 ? 0.0 : 1.0;
            stop = clock.update(t, at(x), 10) + "@" + t;
            if (stop.startsWith("@")) stop = "";
        }
        assertEquals(GoToAction.NO_PROGRESS + "@1200", stop);
    }

    @Test
    void gettingAWholeBlockCloserRestartsTheGainClock() {
        clock.start(0, at(0.0), 10);
        double goal = 10;
        for (long t = 1; t <= 3000; t++) {
            if (t % 600 == 0) goal -= 1.0;
            double x = (t / 10) % 2 == 0 ? 0.0 : 1.0;
            String stop = clock.update(t, at(x), goal);
            assertEquals("", stop, "tick " + t);
        }
    }

    @Test
    void lessThanABlockOfGainDoesNotCount() {
        clock.start(0, at(0.0), 10);
        String stop = "";
        for (long t = 1; t <= 1300 && stop.isEmpty(); t++) {
            double x = (t / 10) % 2 == 0 ? 0.0 : 1.0;
            stop = clock.update(t, at(x), 10 - 0.9 * Math.min(1, t / 600.0));
        }
        assertEquals(GoToAction.NO_PROGRESS, stop);
    }

    @Test
    void startResetsBothClocks() {
        clock.start(0, at(0.5), 10);
        assertEquals("", run(1, 199, 0.5, 10));
        clock.start(300, at(0.5), 10);
        assertEquals("", run(301, 499, 0.5, 10));
        assertEquals(GoToAction.STUCK, clock.update(500, at(0.5), 10));
    }
}
