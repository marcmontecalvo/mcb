package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A walk the clocks end names what hindered it last (another body, cells somebody took, a motor that ran out of
 * time) rather than plain stuck / no_progress, which callers read as the stand's fault.
 */
class NavigatorEndReasonTest {
    private static final Cell WALL_LOW = new Cell(5, 64, 0), WALL_HIGH = new Cell(5, 65, 0);
    private static final String STONE = "minecraft:stone";

    private static NavRig corridor() {
        return NavRig.scripted().floor(0, 20, 0, 0, 64);
    }

    /** A one-wide corridor closed by a two-high stone wall at x = 5. */
    private static NavRig walled() {
        NavRig rig = NavRig.scripted().floor(0, 10, 0, 0, 64);
        rig.block(5, 64, 0, STONE).block(5, 65, 0, STONE);
        return rig;
    }

    /** Somebody nobody may hit out of the way (a farm animal would be shoved aside). */
    private static Entity person(double x) {
        return new Entity("u1", "minecraft:player", x, 64, 0.5, .6, 1.8, null, true, false);
    }

    /** The motor makes a route point and then does nothing more until the walk is ended or max ticks pass. */
    private static void stall(NavRig rig, GoToAction walk, MotorStatus.Kind kind, int max) {
        for (int i = 0; i < max && walk.status() == Action.Status.RUNNING; i++) {
            rig.report(kind, MotorStatus.State.FOLLOWING, "", 1, List.of(), List.of());
            rig.tick();
        }
    }

    private static GoToAction toTheStep(NavRig rig, WalkRules rules) {
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0), rules);
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 4, List.of(), List.of());
        rig.tick();
        assertEquals(1, rig.motor.steps.size(), "the step is handed over once the walk to the wall is done");
        return walk;
    }

    private static void stallStep(NavRig rig, GoToAction walk, int max) {
        for (int i = 0; i < max && walk.status() == Action.Status.RUNNING; i++) {
            rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of());
            rig.tick();
        }
    }

    // ---- another body in the way ----

    @Test
    void aWalkThatMadeNoProgressForABodyInTheWayAndThenStalledEndsBodyInWay() {
        NavRig rig = corridor();
        rig.entities.add(person(3.5));
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 3, List.of(), List.of());
        rig.tick();
        stall(rig, walk, MotorStatus.Kind.ROUTE, 400);
        assertEquals(GoToAction.BODY_IN_WAY, walk.reason(), walk.detail());
        assertEquals("route_no_progress", walk.outcome().motorReason());
    }

    @Test
    void theSameStallWithNobodyInTheWayEndsStuckAsBefore() {
        NavRig rig = corridor();
        rig.entities.add(person(12.5));
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 3, List.of(), List.of());
        rig.tick();
        stall(rig, walk, MotorStatus.Kind.ROUTE, 400);
        assertEquals(GoToAction.STUCK, walk.reason(), walk.detail());
    }

    @Test
    void aWalkThatCompletedAStepSinceTheBodyInTheWayEndsWithTheClocksOwnReason() {
        NavRig rig = walled();
        rig.entities.add(person(2.0));
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 2, List.of(), List.of());
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 4, List.of(), List.of());
        rig.tick();
        assertEquals(1, rig.motor.steps.size());
        stallStep(rig, walk, 1500);
        assertEquals(GoToAction.NO_PROGRESS, walk.reason(), "the body was passed; the stall that followed is the walk's own");
    }

    // ---- cells taken ----

    @Test
    void aWalkThatLostItsCellsToAnotherAndThenStalledEndsCellsTaken() {
        NavRig rig = walled();
        Set<Cell> theirs = new HashSet<>();
        GoToAction walk = toTheStep(rig, WalkRules.OPEN.withOthers(theirs::contains));
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of(WALL_HIGH));
        rig.tick();
        theirs.addAll(List.of(WALL_LOW, WALL_HIGH));
        rig.tick();
        assertEquals(List.of(Following.TAKEN), rig.motor.cancels.subList(0, 1));
        theirs.clear(); // the other job let them go again: the walk plans the cut once more and the motor stalls on it
        rig.tick();
        stallStep(rig, walk, 1500);
        assertEquals(GoToAction.CELLS_TAKEN, walk.reason(), walk.detail());
    }

    // ---- a motor that ran out of time ----

    @Test
    void aStepThatRanOutOfTimeAndThenStalledEndsDeadline() {
        NavRig rig = walled();
        GoToAction walk = toTheStep(rig, WalkRules.OPEN);
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.NEEDS_REPLAN, "native_step_deadline", 0, List.of(), List.of());
        rig.tick();
        stallStep(rig, walk, 1500);
        assertEquals(GoToAction.DEADLINE, walk.reason(), walk.detail());
        assertEquals("native_step_deadline", walk.outcome().motorReason());
    }

    @Test
    void aRouteThatRanOutOfTimeAndThenStalledEndsDeadline() {
        NavRig rig = corridor();
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_step_deadline", 3, List.of(), List.of());
        rig.tick();
        stall(rig, walk, MotorStatus.Kind.ROUTE, 400);
        assertEquals(GoToAction.DEADLINE, walk.reason(), walk.detail());
    }

    @Test
    void aGapThatRanOutOfTimeIsADeadlineToo() {
        NavRig rig = NavRig.scripted().floor(0, 3, 0, 0, 64).floor(6, 10, 0, 0, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(9, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 3, List.of(), List.of());
        rig.tick();
        assertEquals(1, rig.motor.gaps.size());
        rig.report(MotorStatus.Kind.GAP, MotorStatus.State.NEEDS_REPLAN, "native_gap_deadline", 0, List.of(), List.of());
        rig.tick();
        stall(rig, walk, MotorStatus.Kind.GAP, 1500);
        assertEquals(GoToAction.DEADLINE, walk.reason(), walk.detail());
    }

    // ---- unchanged ----

    @Test
    void theCodesAreDistinctFromTheClocksAndFromEachOther() {
        Set<String> codes = new HashSet<>(List.of(GoToAction.BODY_IN_WAY, GoToAction.CELLS_TAKEN, GoToAction.DEADLINE,
            GoToAction.STUCK, GoToAction.NO_PROGRESS, GoToAction.UNREACHABLE, GoToAction.NO_SPOT));
        assertEquals(7, codes.size());
    }
}
