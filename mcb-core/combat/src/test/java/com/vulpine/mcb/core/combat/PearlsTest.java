package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.FallDamage;
import org.junit.jupiter.api.Test;

class PearlsTest {
    private static final double WALK = 0.28;  // a sprint, blocks per tick
    private static final double HEALTHY = 20;

    @Test
    void aLevelThrowFlightIsTheDragAndGravityOfTheGame() {
        // one tick: moves at 1.5, then drag and gravity; after the first tick of a level throw the pearl sinks .03
        Pearls.Flight f = Pearls.flight(0, Pearls.EYE);
        assertTrue(f.distance() > 10 && f.distance() < 40, "was " + f.distance());
        assertTrue(f.ticks() > 5, "was " + f.ticks());
    }

    @Test
    void theFlightIsTheRecordedOne() {
        // pearl-floor etc.: it starts .1 under the eye; each tick gravity, then drag, then the ray along the new velocity;
        // a hit sets the thrower down where the pearl stood before that step, and that tick counts.
        double pitch = -30, drop = Pearls.EYE;
        double rad = Math.toRadians(pitch);
        double vx = 1.5 * Math.cos(rad), vy = -1.5 * Math.sin(rad), x = 0, y = -0.1;
        int ticks = 0;
        while (true) {
            vy = (vy - 0.03) * 0.99;
            vx *= 0.99;
            ticks++;
            if (y + vy <= -drop && vy < 0) break;
            x += vx;
            y += vy;
        }
        Pearls.Flight f = Pearls.flight(pitch, drop);
        assertEquals(x, f.distance(), 1e-9);
        assertEquals(ticks, f.ticks());
    }

    @Test
    void aHigherArcFliesFartherUpToTheBestPitch() {
        double level = Pearls.flight(0, Pearls.EYE).distance();
        double up = Pearls.flight(-30, Pearls.EYE).distance();
        double steep = Pearls.flight(-80, Pearls.EYE).distance();
        assertTrue(up > level);
        assertTrue(steep < up);
    }

    @Test
    void landingOnGroundBelowTheEyesFliesFartherThanLevel() {
        assertTrue(Pearls.flight(-30, Pearls.EYE + 5).distance() > Pearls.flight(-30, Pearls.EYE).distance());
    }

    @Test
    void theBestReachIsTheFarthestLandingOverThePitches() {
        Pearls.Flight best = Pearls.farthest(Pearls.EYE);
        for (int pitch = -85; pitch <= 85; pitch += 5) assertTrue(best.distance() >= Pearls.flight(pitch, Pearls.EYE).distance() - 1e-9);
    }

    @Test
    void aGapFarAcrossIsClosedFasterThanWalked() {
        Pearls.Hop hop = Pearls.close(40, WALK, HEALTHY, 1);
        assertNotNull(hop);
        assertTrue(hop.ticks() < 40 / WALK);
        assertEquals(Pearls.DAMAGE, hop.cost());
    }

    @Test
    void aMiddlingGapIsWalkedBecauseFiveHealthBuysFewSeconds() {
        // 26 blocks at a sprint is about 4.5 s on foot; the pearl saves under 3 s of it: not worth 2.5 hearts
        assertNull(Pearls.close(26, WALK, HEALTHY, 1));
    }

    @Test
    void aFoeWalkingTowardUsShortensTheWalkSoTheSameGapIsWalked() {
        assertNotNull(Pearls.close(40, WALK, 0, HEALTHY, 1));
        // both close at a sprint: the gap is crossed in half the ticks, the pearl saves too little
        assertNull(Pearls.close(40, WALK, WALK, HEALTHY, 1));
    }

    @Test
    void aNegativeClosingIsAFoeGoingAwayAndLengthensTheWalk() {
        assertNotNull(Pearls.close(30, WALK, -0.1, HEALTHY, 1));
    }

    @Test
    void aNearGapIsWalked() {
        assertNull(Pearls.close(6, WALK, HEALTHY, 1));
    }

    @Test
    void aGapUnderTheBodysMinimumIsWalkedHoweverSlowTheWalk() {
        assertNull(Pearls.close(Pearls.MIN_HOP - 0.5, 0.05, HEALTHY, 1));
        assertNotNull(Pearls.close(Pearls.MIN_HOP, 0.05, HEALTHY, 1));
    }

    @Test
    void noPearlNoHop() {
        assertNull(Pearls.close(40, WALK, HEALTHY, 0));
    }

    @Test
    void aBodyThePearlWouldLeaveBelowTheFloorWalks() {
        assertNull(Pearls.close(40, WALK, FallDamage.HEALTH_FLOOR + Pearls.DAMAGE - 0.5, 1));
        assertNotNull(Pearls.close(40, WALK, FallDamage.HEALTH_FLOOR + Pearls.DAMAGE, 1));
    }

    @Test
    void aPearlIsOutOfReachBeyondItsFarthestThrow() {
        double far = Pearls.farthest(Pearls.EYE).distance();
        assertNull(Pearls.close(far + 5, WALK, HEALTHY, 1));
    }

    @Test
    void aChaserCloseBehindIsEscapedByPearl() {
        Pearls.Hop hop = Pearls.escape(3, 0.23, WALK, HEALTHY, 1);
        assertNotNull(hop);
        assertTrue(hop.gap() > 3 + 0.28 * hop.ticks() - 0.23 * hop.ticks());
    }

    @Test
    void aChaserSlowerThanTheBodyIsOutRunNotPearled() {
        assertNull(Pearls.escape(8, 0.1, WALK, HEALTHY, 1));
    }

    @Test
    void escapeNeedsAPearlAndHealthToSpare() {
        assertNull(Pearls.escape(3, 0.23, WALK, HEALTHY, 0));
        assertNull(Pearls.escape(3, 0.23, WALK, FallDamage.HEALTH_FLOOR, 1));
        assertFalse(Pearls.escape(3, 0.23, WALK, HEALTHY, 2) == null);
    }

    @Test
    void aThrowCarriesTheThrowersRunNotJustTheLook() {
        // the game adds the thrower's movement to the throw (the simulator's EnderPearls): a body running north at .28
        // sends the pearl .28 faster north, and keeps its height when it stands on the ground
        double[] v = Pearls.launch(180, 0, new double[] {0, -0.0784, -0.28}, true);
        assertEquals(0, v[0], 1e-9);
        assertEquals(0, v[1], 1e-9);
        assertEquals(-1.5 - 0.28, v[2], 1e-9);
        double[] air = Pearls.launch(0, 0, new double[] {0, 0.3, 0}, false);
        assertEquals(0.3, air[1], 1e-9);
    }
}
