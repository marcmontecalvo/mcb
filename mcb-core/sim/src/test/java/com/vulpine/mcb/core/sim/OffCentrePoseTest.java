package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** A body can stand anywhere in a cell, not only at its middle: reach and sight read the exact eye. */
class OffCentrePoseTest {
    /** The dirt at (5,1,0) has its nearest point 4.54 from the eye of a body at the middle of (0,1,0): out of the 4.5 reach. */
    private static final Cell TARGET = c(5, 1, 0);

    private static Simulation flatWithTarget() {
        Simulation sim = T.flat();
        sim.world().set(TARGET, T.DIRT);
        return sim;
    }

    @Test
    void aBodyAddedByCellStandsAtTheMiddleOfItsCell() {
        SimBody b = T.flat().addBody("a", c(0, 1, 0));
        assertEquals(0.5, b.pose().x(), 0);
        assertEquals(1.0, b.pose().y(), 0);
        assertEquals(0.5, b.pose().z(), 0);
    }

    @Test
    void aBodyAddedAtAnExactPoseStandsThereAndItsCellIsTheOneItsFeetAreIn() {
        SimBody b = T.flat().addBody("a", 0.8125, 1, 0.3125);
        Pose p = b.pose();
        assertEquals(0.8125, p.x(), 0);
        assertEquals(1.0, p.y(), 0);
        assertEquals(0.3125, p.z(), 0);
        assertTrue(p.onGround());
        assertEquals(c(0, 1, 0), b.feet());
    }

    @Test
    void reachIsJudgedFromTheExactEyeSoAnOffCentreBodyReachesWhatTheMiddleCannot() {
        Simulation sim = flatWithTarget();
        SimBody middle = sim.addBody("mid", c(0, 1, 0));
        Action refused = middle.breakBlock(TARGET);
        assertEquals(Action.Status.FAILED, refused.status());
        assertEquals(SimReasons.OUT_OF_REACH, refused.reason());

        sim.world().set(c(5, 1, 2), T.DIRT);
        SimBody leaning = sim.addBody("lean", 0.8, 1, 2.5);
        Action ok = leaning.breakBlock(c(5, 1, 2));
        assertNotEquals(Action.Status.FAILED, ok.status(), ok::detail);
    }

    @Test
    void theSameBodyMovedOffCentreChangesItsVerdictAndTheReachUnitAgrees() {
        Simulation sim = flatWithTarget();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        ReachCheck check = new ReachCheck(sim.reachWorld());
        assertEquals("out_of_reach", check.breakFrom(ReachCheck.eye(b.pose()), TARGET).reason());

        b.setPose(0.8, 1, 0.5);
        assertTrue(check.breakFrom(ReachCheck.eye(b.pose()), TARGET).ok());
        assertNotEquals(Action.Status.FAILED, b.breakBlock(TARGET).status());
    }

    @Test
    void settingAPoseCancelsWhatTheBodyWasDoingAndKeepsItStill() {
        Simulation sim = flatWithTarget();
        sim.world().set(c(1, 1, 0), T.DIRT);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        b.breakBlock(c(1, 1, 0));
        T.steps(sim, 2);
        assertTrue(b.busy());
        b.setPose(0.2, 1, 0.7);
        assertTrue(!b.busy());
        T.steps(sim, 3);
        assertEquals(0.2, b.pose().x(), 1e-9);
        assertEquals(0.7, b.pose().z(), 1e-9);
    }

    @Test
    void aPoseOutsideAStandableOrFreeCellIsRefused() {
        Simulation sim = T.flat();
        sim.addBody("taken", c(3, 1, 3));
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("a", 3.4, 1, 3.6), "the cell is another body's");
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("b", 2.5, 5, 2.5), "no floor under it");
        assertThrows(IllegalArgumentException.class, () -> sim.addBody("taken", 7.5, 1, 7.5), "the id is used");
    }

    @Test
    void aBodyStandingStillKeepsItsOffCentrePose() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", 0.8, 1, 0.8);
        T.steps(sim, 5);
        assertEquals(0.8, b.pose().x(), 1e-9);
        assertEquals(0.8, b.pose().z(), 1e-9);
    }
}
