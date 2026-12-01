package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ProgressTest {
    private static final Node A = new Node(1, 64, 1), B = new Node(50, 64, 1);
    private static final Cell ATA = new Cell(1, 64, 1), ATB = new Cell(50, 64, 1);
    private final Progress progress = new Progress();

    private static RoutePlanner.Partial partial(double from, double left, Node toward) {
        return new RoutePlanner.Partial(null, from, left, toward, false);
    }

    private boolean acceptsByLine(double from, double left) {
        return progress.accepts(new RoutePlanner.Partial(null, from, left, A, true));
    }

    private boolean accepts(double from, double left) {
        return progress.accepts(partial(from, left, A));
    }

    @Test
    void aRouteMustEndAWholeGainNearerThanItsStart() {
        assertFalse(accepts(100, 100 - Progress.GAIN + 0.01));
        assertTrue(accepts(100, 100 - Progress.GAIN));
    }

    @Test
    void walkingAwayAgainFromThePlaceAPartialRouteEndedIsNotProgress() {
        assertTrue(accepts(300, 200));
        progress.walked();
        // Back at the start (or further off): the same end is offered again.
        assertFalse(accepts(300, 200));
        assertFalse(accepts(400, 190));
        assertTrue(accepts(300, 180));
    }

    @Test
    void aRouteBrokenOffBeforeItsEndMayBeTakenAgain() {
        assertTrue(accepts(300, 200));
        assertTrue(accepts(290, 200));
    }

    @Test
    void onlyAPromiseLowerThanAnyBeforeIsARecord() {
        accepts(300, 200);
        assertTrue(progress.record());
        accepts(290, 200);
        assertFalse(progress.record());
        accepts(290, 200 - Progress.GAIN);
        assertTrue(progress.record());
    }

    @Test
    void theBarStartsOverOnceWhenItsEndIsNoStandAnyMore() {
        accepts(300, 200);
        progress.walked();
        progress.ends(Set.of(ATA, ATB));
        assertFalse(accepts(900, 800), "the end is still there");
        progress.ends(Set.of(ATB));
        assertTrue(progress.accepts(partial(900, 800, B)));
        progress.walked();
        progress.ends(Set.of(ATA));
        assertTrue(accepts(900, 800));
        progress.walked();
        progress.ends(Set.of(ATB));
        assertFalse(progress.accepts(partial(900, 800, B)), "A was given up before");
    }

    @Test
    void anEstimateByTheLineAndOneOfTheTerrainHaveBarsOfTheirOwn() {
        assertTrue(acceptsByLine(400, 300));
        progress.walked();
        assertTrue(accepts(6000, 5000), "the terrain is priced from here on");
        progress.walked();
        assertFalse(acceptsByLine(350, 290), "the line is no nearer than it was");
        assertFalse(accepts(5500, 4990));
        assertTrue(acceptsByLine(350, 280));
    }

    @Test
    void aNearGoalHasOneBarForTheWholeWalk() {
        accepts(300, 200);
        progress.walked();
        progress.ends(Set.of());
        assertFalse(accepts(300, 200));
    }

    @Test
    void whateverTheSearchesOfferTheWalkTakesFinitelyMany() {
        Random random = new Random(7);
        double start = 4000;
        int walked = 0;
        for (int i = 0; i < 100_000; i++) {
            double from = random.nextDouble() * start;
            if (!accepts(from, Math.max(0, from - random.nextDouble() * 60))) continue;
            progress.walked();
            walked++;
        }
        assertTrue(walked <= Math.ceil(start / Progress.GAIN), "walked " + walked);
        assertEquals(17.815, Progress.GAIN, 1e-9);
    }
}
