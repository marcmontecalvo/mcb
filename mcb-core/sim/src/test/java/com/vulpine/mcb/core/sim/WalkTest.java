package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.WalkThenAct;
import com.vulpine.mcb.core.world.Box;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WalkTest {
    private static final String STONE = T.STONE;

    @Test
    void walks21BlocksInAboutHundredTicks() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(21, 1, 0)));
        assertEquals(Action.Status.RUNNING, a.status());
        assertTrue(b.busy());
        assertEquals("goTo", b.currentOp());
        int ticks = T.run(sim, a, 200);
        assertEquals(Action.Status.DONE, a.status());
        assertTrue(Math.abs(ticks - 100) <= 1, "ticks " + ticks);
        assertEquals(c(21, 1, 0), b.feet());
        assertEquals(21.5, b.pose().x(), 1e-9);
        assertFalse(b.busy());
        assertNull(b.currentOp());
        assertEquals(21.0, sim.result().bodies().get("a").walkedBlocks(), 1e-6);
    }

    @Test
    void poseInterpolatesAndFacesTheDirectionOfTravel() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Pose start = b.pose();
        assertEquals(0.5, start.x(), 1e-9);
        assertEquals(1.0, start.y(), 1e-9);
        assertEquals(0.5, start.z(), 1e-9);
        assertTrue(start.onGround());
        assertEquals(0f, start.pitch());
        b.goTo(Goal.standOn(c(5, 1, 0)));
        T.steps(sim, 10);
        Pose mid = b.pose();
        assertEquals(0.5 + 2.1, mid.x(), 1e-6);
        assertEquals(-90f, mid.yaw(), 0.01);
        assertEquals(c(2, 1, 0), mid.cell());
        assertEquals(c(2, 1, 0), b.feet());
        b.cancel();
        SimBody west = sim.addBody("w", c(10, 1, 5));
        west.goTo(Goal.standOn(c(5, 1, 5)));
        T.steps(sim, 3);
        assertEquals(90f, west.pose().yaw(), 0.01);
        west.cancel();
        SimBody south = sim.addBody("s", c(20, 1, 0));
        south.goTo(Goal.standOn(c(20, 1, 5)));
        T.steps(sim, 3);
        assertEquals(0f, south.pose().yaw(), 0.01);
        south.cancel();
        SimBody north = sim.addBody("n", c(20, 1, 8));
        north.goTo(Goal.standOn(c(20, 1, 3)));
        T.steps(sim, 3);
        assertEquals(180f, north.pose().yaw(), 0.01);
    }

    @Test
    void alreadyOnTheGoalIsDoneOnTheFirstBodyTick() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(3, 1, 3));
        Action a = b.goTo(Goal.standOn(c(3, 1, 3), c(9, 1, 9)));
        assertEquals(Action.Status.RUNNING, a.status());
        assertEquals(1, T.run(sim, a, 5));
        assertEquals(Action.Status.DONE, a.status());
        assertEquals(c(3, 1, 3), b.feet());
    }

    @Test
    void doneInPhaseFourOfTheSameStepWhenCalledFromTheJobTick() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(3, 1, 3));
        Action[] got = new Action[1];
        long[] seenDoneAt = {-1};
        sim.start(new T.ProbeJob("j", t -> {
            if (got[0] == null) got[0] = b.goTo(Goal.standOn(c(3, 1, 3)));
            else if (got[0].status().terminal() && seenDoneAt[0] < 0) seenDoneAt[0] = t;
        }));
        sim.step();
        assertEquals(Action.Status.DONE, got[0].status());
        sim.step();
        assertEquals(2, seenDoneAt[0]);
    }

    @Test
    void diagonalPathIsShorterThanTwoStraightLegs() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(5, 1, 5)));
        int ticks = T.run(sim, a, 100);
        assertTrue(ticks >= 33 && ticks <= 35, "ticks " + ticks);
        assertEquals(5 * Math.sqrt(2), sim.result().bodies().get("a").walkedBlocks(), 1e-6);
    }

    @Test
    void aDiagonalCannotCutACornerOfASolidBlock() {
        Simulation sim = T.flat();
        sim.world().set(c(1, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(1, 1, 1)));
        int ticks = T.run(sim, a, 100);
        assertEquals(Action.Status.DONE, a.status());
        assertEquals(2.0, sim.result().bodies().get("a").walkedBlocks(), 1e-6);
        assertTrue(ticks >= 9, "ticks " + ticks);
    }

    @Test
    void aDiagonalCannotCutACornerWithLowHeadroom() {
        Simulation sim = T.flat();
        sim.world().set(c(1, 2, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        T.run(sim, b.goTo(Goal.standOn(c(1, 1, 1))), 100);
        assertEquals(2.0, sim.result().bodies().get("a").walkedBlocks(), 1e-6);
    }

    @Test
    void stepsUpAtClimbSpeedAndDropsAtWalkSpeed() {
        Simulation sim = T.flat();
        sim.world().set(c(3, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action up = b.goTo(Goal.standOn(c(3, 2, 0)));
        int ticksUp = T.run(sim, up, 100);
        assertEquals(Action.Status.DONE, up.status());
        assertEquals(2.0, b.pose().y(), 1e-9);
        // 2 blocks at 0.21 plus one climb at 0.11
        assertTrue(Math.abs(ticksUp - (2 / 0.21 + 1 / 0.11)) <= 1.5, "ticks " + ticksUp);
        Action down = b.goTo(Goal.standOn(c(5, 1, 0)));
        int ticksDown = T.run(sim, down, 100);
        assertEquals(Action.Status.DONE, down.status());
        assertEquals(1.0, b.pose().y(), 1e-9);
        assertTrue(Math.abs(ticksDown - 2 / 0.21) <= 1.5, "ticks " + ticksDown);
    }

    @Test
    void poseHeightFollowsTheEdgeWhileClimbing() {
        Simulation sim = T.flat();
        sim.world().set(c(1, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        b.goTo(Goal.standOn(c(1, 2, 0)));
        T.steps(sim, 5);
        double y = b.pose().y();
        assertTrue(y > 1.0 && y < 2.0, "y " + y);
    }

    @Test
    void aStepUpNeedsHeadroomAboveTheCurrentHead() {
        Simulation sim = T.corridor(1);
        sim.world().set(c(1, 1, 0), STONE);
        sim.world().set(c(0, 3, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(1, 2, 0)));
        assertEquals("unreachable", a.reason());
    }

    @Test
    void dropsOfThreeWorkAndOfFourDoNot() {
        Simulation sim = T.flat();
        for (int y = 1; y <= 3; y++) sim.world().set(c(0, y, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 4, 0));
        Action ok = b.goTo(Goal.standOn(c(1, 1, 0)));
        T.run(sim, ok, 100);
        assertEquals(Action.Status.DONE, ok.status());
        sim.world().fill(new Box(c(10, 1, 0), c(10, 4, 0)), STONE);
        SimBody tall = sim.addBody("t", c(10, 5, 0));
        Action no = tall.goTo(Goal.standOn(c(11, 1, 0)));
        assertEquals(Action.Status.FAILED, no.status());
        assertEquals("unreachable", no.reason());
    }

    @Test
    void anEnclosedGoalIsUnreachableAtOnce() {
        Simulation sim = T.flat();
        sim.world().fill(new Box(c(4, 1, -1), c(6, 2, 1)), STONE);
        sim.world().fill(new Box(c(5, 1, 0), c(5, 2, 0)), T.AIR);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(5, 1, 0)));
        assertEquals(Action.Status.FAILED, a.status());
        assertEquals("unreachable", a.reason());
        assertFalse(b.busy());
        assertEquals(1, sim.result().bodies().get("a").failures().get("unreachable"));
    }

    @Test
    void aGoalWithNoStandableCellIsNoSpot() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(5, 5, 5)));
        assertEquals("no_spot", a.reason());
        Action r = b.goTo(Goal.reachToBreak(c(500, 500, 500)));
        assertEquals("no_spot", r.reason());
    }

    @Test
    void aSecondRequestWhileWalkingIsBusy() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        b.goTo(Goal.standOn(c(5, 1, 0)));
        Action again = b.goTo(Goal.standOn(c(1, 1, 0)));
        assertEquals(Action.Status.FAILED, again.status());
        assertEquals("busy", again.reason());
        assertTrue(b.busy());
        assertEquals(1, sim.result().bodies().get("a").failures().get("busy"));
        assertEquals(2, sim.result().bodies().get("a").actions());
    }

    @Test
    void aBodyThatCannotPassAPersonWaitsThenFailsNoProgress() {
        Simulation sim = T.corridor(1);
        sim.addHuman(SimHuman.scripted("p", c(5, 1, 0)));
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 1));
        WalkThenAct task = new WalkThenAct(b, Goal.standOn(c(9, 1, 0)), x -> x.equip(STONE));
        sim.start(new T.TaskJob("j", task));
        SimResult r = sim.runJobs(1000);
        assertTrue(r.finished());
        assertEquals("FAILED", r.jobs().get("j"));
        assertEquals("no_progress", task.reason());
        assertEquals(100, r.bodies().get("a").blocked());
        assertEquals(1, r.bodies().get("a").failures().get("no_progress"));
        assertEquals(c(4, 1, 0), b.feet());
    }

    @Test
    void blockedReadsTrueWhileWaiting() {
        Simulation sim = T.corridor(1);
        sim.addHuman(SimHuman.scripted("p", c(2, 1, 0)));
        SimBody b = sim.addBody("a", c(0, 1, 0));
        b.goTo(Goal.standOn(c(5, 1, 0)));
        assertFalse(b.blocked());
        T.steps(sim, 30);
        assertTrue(b.blocked());
    }

    @Test
    void aBlockedWalkContinuesWhenThePersonLeaves() {
        Simulation sim = T.corridor(1);
        SimHuman p = SimHuman.scripted("p", c(2, 1, 0)).at(30).moveTo(c(11, 1, 0));
        sim.addHuman(p);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(5, 1, 0)));
        T.run(sim, a, 200);
        assertEquals(Action.Status.DONE, a.status());
        assertFalse(b.blocked());
    }

    @Test
    void twoBodiesMeetingInATwoWideCorridorBothArrive() {
        Simulation sim = T.corridor(2);
        SimBody a = sim.addBody("a", c(0, 1, 0), T.items(STONE, 1));
        SimBody b = sim.addBody("b", c(9, 1, 0), T.items(STONE, 1));
        sim.start(new T.TaskJob("j",
            new WalkThenAct(a, Goal.standOn(c(8, 1, 0)), x -> x.equip(STONE)),
            new WalkThenAct(b, Goal.standOn(c(1, 1, 0)), x -> x.equip(STONE))));
        SimResult r = sim.runJobs(1000);
        assertEquals("DONE", r.jobs().get("j"), r.table());
        assertEquals(c(8, 1, 0), a.feet());
        assertEquals(c(1, 1, 0), b.feet());
        assertTrue(r.ticksWithin2() > 0);
        assertTrue(r.closestBodies() >= 1.0 - 1e-9, "closest " + r.closestBodies());
        assertTrue(r.ticks() < 200);
    }

    @Test
    void theSecondBodyToAStandOnCellIsLeftWithNoSpot() {
        Simulation sim = T.flat();
        SimBody a = sim.addBody("a", c(0, 1, 0));
        SimBody b = sim.addBody("b", c(0, 1, 2));
        Action ha = a.goTo(Goal.standOn(c(5, 1, 1)));
        Action hb = b.goTo(Goal.standOn(c(5, 1, 1)));
        T.run(sim, ha, 100);
        T.run(sim, hb, 200);
        assertEquals(Action.Status.DONE, ha.status());
        assertEquals(Action.Status.FAILED, hb.status());
        assertEquals("no_spot", hb.reason());
        assertEquals(c(5, 1, 1), a.feet());
    }

    @Test
    void aGoalOccupiedByAPersonIsNotAGoalCell() {
        Simulation sim = T.flat();
        sim.addHuman(SimHuman.scripted("p", c(5, 1, 1)));
        SimBody b = sim.addBody("a", c(0, 1, 0));
        assertEquals("no_spot", b.goTo(Goal.standOn(c(5, 1, 1))).reason());
        Action ok = b.goTo(Goal.standOn(c(5, 1, 1), c(6, 1, 1)));
        T.run(sim, ok, 100);
        assertEquals(c(6, 1, 1), b.feet());
    }

    @Test
    void aReachGoalBehindAWallPicksASpotWithLineOfSight() {
        Simulation sim = T.flat();
        sim.world().fill(new Box(c(3, 1, -3), c(3, 2, 3)), STONE);
        sim.world().set(c(5, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.reachToBreak(c(5, 1, 0)));
        int ticks = T.run(sim, a, 200);
        assertEquals(Action.Status.DONE, a.status());
        assertNull(sim.rules().reach(sim.world(), b.feet(), c(5, 1, 0), Goal.Purpose.BREAK));
        assertTrue(b.feet().x() >= 4, "feet " + b.feet());
        assertTrue(ticks > 20, "went around the wall: " + ticks);
    }

    @Test
    void reachGoalsExcludeTheTargetAvoidedCellsAndForPlaceTheHeadCell() {
        Simulation strip = T.corridor(1);
        SimBody s = strip.addBody("s", c(0, 1, 0));
        Action place = s.goTo(Goal.reachToPlace(c(8, 2, 0), "minecraft:stone", Set.of(c(7, 1, 0))));
        T.run(strip, place, 200);
        assertEquals(Action.Status.DONE, place.status());
        assertTrue(s.feet().x() != 7 && s.feet().x() >= 4, "feet " + s.feet());

        Simulation sim = T.flat();
        sim.world().set(c(10, 2, 0), STONE);
        SimBody p = sim.addBody("p", c(10, 1, 3));
        Action pl = p.goTo(Goal.reachToPlace(c(10, 2, 0), "minecraft:stone"));
        T.run(sim, pl, 100);
        assertFalse(p.feet().equals(c(10, 1, 0)), "must not stand with the head in the target");
        SimBody u = sim.addBody("u", c(0, 1, 0));
        Action use = u.goTo(Goal.reachToUse(c(0, 1, 5), Set.of()));
        T.run(sim, use, 100);
        assertEquals(Action.Status.DONE, use.status());
    }

    @Test
    void aReachGoalKeepsToTheAskedDistance() {
        Simulation sim = T.flat();
        sim.world().set(c(10, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        T.run(sim, b.goTo(Goal.reachToUse(c(10, 1, 0))), 200);
        assertEquals(c(6, 1, 0), b.feet());
        Action close = b.goTo(Goal.reachToUse(c(10, 1, 0)).within(2));
        T.run(sim, close, 200);
        assertEquals(Action.Status.DONE, close.status());
        assertEquals(c(9, 1, 0), b.feet(), "the eye is 1.12 above the target's centre");
    }

    @Test
    void nearEndsAtTheFirstCellInside() {
        Simulation sim = T.flat();
        sim.world().set(c(10, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.near(c(10, 1, 0), 3));
        T.run(sim, a, 200);
        assertEquals(Action.Status.DONE, a.status());
        assertEquals(c(7, 1, 0), b.feet());
        Action up = b.goTo(Goal.near(c(10, 5, 0), 4, 0));
        assertEquals("no_spot", up.reason(), "nothing stands at that height");
        Action here = b.goTo(Goal.near(c(7, 2, 0), 2), WalkRules.OPEN.withNoFallDamage());
        T.run(sim, here, 5);
        assertEquals(c(7, 1, 0), b.feet());
    }

    @Test
    void walkReplansWhenTheNextCellIsNoLongerStandable() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(6, 1, 0)));
        T.steps(sim, 10);
        sim.world().set(c(3, 1, 0), STONE);
        sim.world().set(c(3, 2, 0), STONE);
        sim.world().set(c(3, 3, 0), STONE);
        T.run(sim, a, 200);
        assertEquals(Action.Status.DONE, a.status());
        assertEquals(c(6, 1, 0), b.feet());
    }

    @Test
    void walkFailsUnreachableWhenTheWorldChangeCutsTheOnlyPath() {
        Simulation sim = T.corridor(1);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(9, 1, 0)));
        T.steps(sim, 10);
        sim.world().set(c(5, 1, 0), STONE);
        sim.world().set(c(5, 2, 0), STONE);
        T.run(sim, a, 200);
        assertEquals("unreachable", a.reason());
    }

    @Test
    void walkFailsNoSpotWhenTheGoalCellIsDestroyedUnderneath() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(6, 1, 0)));
        T.steps(sim, 10);
        sim.world().set(c(6, 0, 0), T.AIR);
        T.run(sim, a, 200);
        assertEquals("no_spot", a.reason());
    }

    @Test
    void arrivingAtACellThatStoppedBeingAGoalContinuesToAnotherGoalCell() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(5, 1, 0), c(5, 1, 3)));
        sim.runUntil(s -> b.pose().x() > 4.7, 100);
        sim.world().set(c(5, 2, 0), STONE);
        T.run(sim, a, 200);
        assertEquals(Action.Status.DONE, a.status());
        assertEquals(c(5, 1, 3), b.feet());
    }

    @Test
    void arrivingWithNoGoalCellLeftFailsNoSpot() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(5, 1, 0)));
        sim.runUntil(s -> b.pose().x() > 4.7, 100);
        sim.world().set(c(5, 2, 0), STONE);
        T.run(sim, a, 200);
        assertEquals("no_spot", a.reason());
    }

    @Test
    void arrivingWithNoPathToTheOtherGoalCellFailsUnreachable() {
        Simulation sim = T.flat();
        sim.world().fill(new Box(c(19, 1, 2), c(21, 2, 4)), STONE);
        sim.world().fill(new Box(c(20, 1, 3), c(20, 2, 3)), T.AIR);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(5, 1, 0), c(20, 1, 3)));
        sim.runUntil(s -> b.pose().x() > 4.7, 100);
        sim.world().set(c(5, 2, 0), STONE);
        T.run(sim, a, 200);
        assertEquals("unreachable", a.reason());
    }

    @Test
    void cancelStopsAtTheNearerEndOfTheEdge() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(9, 1, 0)));
        T.steps(sim, 2); // 0.42 blocks: still on the first edge, nearer its start
        b.cancel();
        assertEquals(Action.Status.FAILED, a.status());
        assertEquals("cancelled", a.reason());
        assertEquals(c(0, 1, 0), b.feet());
        assertEquals(0.5, b.pose().x(), 1e-9);
        assertFalse(b.busy());
        Action c2 = b.goTo(Goal.standOn(c(9, 1, 0)));
        T.steps(sim, 3); // 0.63: nearer the far end
        b.cancel();
        assertEquals("cancelled", c2.reason());
        assertEquals(c(1, 1, 0), b.feet());
        assertEquals(1.5, b.pose().x(), 1e-9);
        assertEquals(2, sim.result().bodies().get("a").failures().get("cancelled"));
        b.cancel(); // nothing running: nothing happens
        assertEquals(2, sim.result().bodies().get("a").failures().get("cancelled"));
    }

    @Test
    void cancelBeforeTheFirstTickLeavesTheBodyWhereItIs() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(c(5, 1, 5)));
        b.cancel();
        assertEquals("cancelled", a.reason());
        assertEquals(c(0, 1, 0), b.feet());
    }

    @Test
    void aBodyHoldsTheCellItMovesInto() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0));
        assertEquals("a", sim.occupant(c(0, 1, 0)).orElseThrow());
        assertEquals("a", sim.occupant(c(0, 2, 0)).orElseThrow());
        assertTrue(sim.occupant(c(1, 1, 0)).isEmpty());
        b.goTo(Goal.standOn(c(5, 1, 0)));
        T.steps(sim, 1);
        assertEquals("a", sim.occupant(c(1, 1, 0)).orElseThrow());
        assertEquals("a", sim.occupant(c(1, 2, 0)).orElseThrow());
        assertTrue(sim.occupant(c(2, 1, 0)).isEmpty());
    }

    @Test
    void jobsCanDriveAWalkThenActToDone() {
        Simulation sim = T.flat();
        SimBody b = sim.addBody("a", c(0, 1, 0), T.items(STONE, 1));
        WalkThenAct task = new WalkThenAct(b, Goal.standOn(c(4, 1, 0)), x -> x.equip(STONE));
        sim.start(new T.TaskJob("j", task));
        SimResult r = sim.runJobs(200);
        assertTrue(r.finished());
        assertEquals(JobStatus.DONE.name(), r.jobs().get("j"));
    }

    @Test
    void aGoalOfManyTargetsEndsWhereTheNearestOfThemIsReached() {
        Simulation sim = T.flat();
        sim.world().set(c(6, 1, 0), STONE);
        sim.world().set(c(18, 1, 0), STONE);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.reachToBreakAny(Set.of(c(18, 1, 0), c(6, 1, 0))));
        T.run(sim, a, 200);
        assertEquals(Action.Status.DONE, a.status());
        assertTrue(b.feet().x() < 6, b.feet().text());
    }
}
