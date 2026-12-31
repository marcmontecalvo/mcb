package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Steps (breaking and placing on the way), gaps and edges no motor can follow. */
class NavigatorEditTest {
    private static final Cell WALL_LOW = new Cell(5, 64, 0), WALL_HIGH = new Cell(5, 65, 0);
    private static final String STONE = "minecraft:stone";

    /** A one-wide corridor closed by a two-high stone wall at x = 5. */
    private static NavRig walled(boolean scripted) {
        NavRig rig = scripted ? NavRig.scripted() : NavRig.walking();
        rig.floor(0, 10, 0, 0, 64);
        rig.block(5, 64, 0, STONE).block(5, 65, 0, STONE);
        return rig;
    }

    /** Scripted: the route to the wall is done and the step order is out. */
    private static GoToAction toTheStep(NavRig rig) {
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 4, List.of(), List.of());
        rig.tick();
        assertEquals(1, rig.motor.steps.size(), "the step is handed over once the walk to the wall is done");
        return walk;
    }

    @Test
    void aWallInTheWayIsBrokenThroughAndTheBrokenBlocksAreRecordedWithTheirPriorState() {
        NavRig rig = walled(false);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(1, rig.motor.steps.size());
        StepOrder step = rig.motor.steps.get(0);
        assertEquals(new Spot(4, 64, 0), step.source());
        // The planner prices the cut itself: it may take the wall's top block and walk over the rest.
        assertTrue(step.breaks().contains(WALL_HIGH), "the cut opens the wall: " + step);
        assertTrue(step.rules().allowBreak());
        assertFalse(step.rules().allowPlace());
        for (Cell c : step.breaks()) {
            assertEquals(STONE, walk.outcome().broken().get(c));
            assertEquals("minecraft:air", rig.world.state(c));
        }
        assertTrue(walk.outcome().placed().isEmpty());
        assertEquals(1, rig.count("native_step_confirmed"));
        assertTrue(walk.advances() > 0);
        assertEquals(step.id(), rig.named("native_step_confirmed").get(0).fields().get("step_id"));
    }

    /** The planner laid the way past the step over the cells the step will change: no edge there can be re-read live. */
    @Test
    void aChangeNextToAStepStillAheadCutsTheRouteAtTheStepForANewPlanFromThere() {
        NavRig rig = walled(true);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.FOLLOWING, "", 1, List.of(), List.of());
        rig.tick();
        rig.block(6, 66, 0, STONE);
        rig.tick();
        assertFalse(rig.motor.cancels.contains("world_changed"), "the walk to the wall goes on: " + rig.motor.cancels);
        NavRig.Event change = rig.named("route_change").get(0);
        assertEquals(false, change.fields().get("kept"));
        assertEquals("edit", change.fields().get("why"));
        assertEquals(4, change.fields().get("cut"), "cut where the motor's stretch ends, before the step");
        rig.body.at(4.5, 64, 0.5);
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 4, List.of(), List.of());
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        List<NavRig.Event> plans = new java.util.ArrayList<>(rig.named("plan_accepted"));
        plans.addAll(rig.named("route_prefetch_started"));
        assertTrue(plans.stream().anyMatch(e -> "4,64,0".equals(e.fields().get("start"))),
            "the way on is planned from the wall, the new block seen: " + plans);
    }

    @Test
    void aChangeOverThePlainWayToAStepIsCheckedAndTheRouteKept() {
        NavRig rig = walled(true);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.FOLLOWING, "", 1, List.of(), List.of());
        rig.tick();
        int cancels = rig.motor.cancels.size();
        rig.block(2, 66, 0, STONE);
        rig.tick();
        assertEquals(cancels, rig.motor.cancels.size(), "a block over the jump room of a level corridor breaks nothing");
        assertEquals(true, rig.named("route_change").get(0).fields().get("kept"));
        assertEquals(Action.Status.RUNNING, walk.status());
        assertEquals(1, rig.count("plan_accepted"));
    }

    @Test
    void stepRulesCarryTheCallersRulesAndTheWalksOwnFootholdsAreProtected() {
        NavRig rig = walled(false);
        rig.run(rig.goTo(NavRig.standOn(8, 64, 0), WalkRules.OPEN.withProtected(java.util.Set.of(new Cell(9, 64, 0)))), 600);
        StepRules rules = rig.motor.steps.get(0).rules();
        assertFalse(rules.protectedCells().contains(new Cell(9, 64, 0)), "only what the step itself would touch goes to the motor");
        assertTrue(rules.tickLimit() >= 20 && rules.tickLimit() <= 400);
        assertTrue(rules.maxSupportStack() >= 1 && rules.maxSupportStack() <= 3);
    }

    @Test
    void aStepThatClaimsToBeDoneButLeftTheWorldAloneExcludesItsEdgeAndReplans() {
        NavRig rig = walled(true);
        GoToAction walk = toTheStep(rig);
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.EDITS_READY, "", 0, List.of(), rig.motor.steps.get(0).breaks());
        rig.tick();
        NavRig.Event failed = rig.named("native_step_failed").get(0);
        assertEquals(EditCheck.NOT_CONFIRMED, failed.fields().get("reason"));
        assertEquals(rig.motor.steps.get(0).id(), failed.fields().get("step_id"));
        assertEquals(Action.Status.RUNNING, walk.status(), "a failed step is a replan, not a failed walk");
        assertEquals(1, (int) rig.named("plan_accepted").get(1).fields().get("excluded"));
        assertEquals(0, rig.count("native_step_confirmed"));
    }

    @Test
    void aMotorThatEditedMoreThanThePlanIsAFaultReportedAsBeyondPlan() {
        NavRig rig = walled(true);
        toTheStep(rig);
        rig.block(5, 64, 0, "minecraft:air");
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.DONE, "", 0, List.of(), List.of(WALL_LOW, new Cell(7, 64, 0)));
        rig.tick();
        assertEquals(EditCheck.BEYOND_PLAN, rig.named("native_step_failed").get(0).fields().get("reason"));
    }

    @Test
    void aStepTheMotorGivesUpOnExcludesItsEdgeAndReplans() {
        NavRig rig = walled(true);
        toTheStep(rig);
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.NEEDS_REPLAN, "native_step_deadline", 0, List.of(), List.of());
        rig.tick();
        assertEquals("native_step_deadline", rig.named("native_step_failed").get(0).fields().get("reason"));
        assertEquals(1, (int) rig.named("plan_accepted").get(1).fields().get("excluded"));
    }

    @Test
    void aWalkEndedInTheMiddleOfAStepTellsOfTheBlocksAlreadyBroken() {
        NavRig rig = walled(true);
        GoToAction walk = toTheStep(rig);
        rig.block(5, 65, 0, "minecraft:air");
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of(WALL_HIGH));
        rig.tick();
        rig.nav.cancel();
        rig.tick();
        assertEquals(java.util.Map.of(WALL_HIGH, STONE), walk.outcome().broken());
    }

    @Test
    void aStepGivenUpHalfwayStillCountsTheBlocksItBroke() {
        NavRig rig = walled(true);
        GoToAction walk = toTheStep(rig);
        rig.block(5, 65, 0, "minecraft:air");
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.NEEDS_REPLAN, "native_step_deadline", 0, List.of(), List.of(WALL_HIGH));
        rig.tick();
        rig.nav.cancel();
        rig.tick();
        assertEquals(java.util.Map.of(WALL_HIGH, STONE), walk.outcome().broken());
    }

    @Test
    void aStepRefusedForTheBodysHealthIsAReplanWithoutBanningTheEdge() {
        NavRig rig = walled(true);
        GoToAction walk = toTheStep(rig);
        // The motor re-reads health before a deep cut: the edge is fine, the body was hurt since the plan.
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.NEEDS_REPLAN, "route_drop_hurts", 0, List.of(), List.of());
        rig.tick();
        assertEquals("route_drop_hurts", rig.named("native_step_failed").get(0).fields().get("reason"));
        assertEquals(Action.Status.RUNNING, walk.status());
        assertEquals(0, (int) rig.named("plan_accepted").get(1).fields().get("excluded"), "health is not the edge's fault");
    }

    @Test
    void whileAStepRunsTheStuckClockIsPausedButTheNoGainClockStillEndsTheWalk() {
        NavRig rig = walled(true);
        GoToAction walk = toTheStep(rig);
        for (int i = 0; i < 300; i++) {
            rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of());
            rig.tick();
        }
        assertEquals(Action.Status.RUNNING, walk.status(), "editing in place is not stuck");
        for (int i = 0; i < 1100 && walk.status() == Action.Status.RUNNING; i++) {
            rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of());
            rig.tick();
        }
        assertEquals(GoToAction.NO_PROGRESS, walk.reason());
    }

    /** As toTheStep, over a wall somebody may come to own. */
    private static GoToAction toTheStep(NavRig rig, Set<Cell> theirs, boolean takenFirst) {
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0), WalkRules.OPEN.withOthers(theirs::contains));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 4, List.of(), List.of());
        if (takenFirst) theirs.addAll(List.of(WALL_LOW, WALL_HIGH));
        rig.tick();
        return walk;
    }

    @Test
    void cellsSomebodyTookAfterThePlanAreNotOrderedCut() {
        NavRig rig = walled(true);
        GoToAction walk = toTheStep(rig, new HashSet<>(), true);
        assertEquals(0, rig.motor.steps.size());
        assertEquals(GoToAction.CELLS_TAKEN, walk.reason(), "planned again: the corridor has no other way, and the cells are why");
        assertEquals(0, (int) rig.named("plan_accepted").get(1).fields().get("excluded"), "the edge is not at fault");
    }

    @Test
    void sandThatWouldFallOutOfACellSomebodyTookIsNotLoosened() {
        NavRig rig = walled(true);
        rig.block(5, 66, 0, "minecraft:sand").block(5, 67, 0, "minecraft:sand");
        Set<Cell> theirs = new HashSet<>();
        rig.goTo(NavRig.standOn(8, 64, 0), WalkRules.OPEN.withOthers(theirs::contains));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 4, List.of(), List.of());
        theirs.add(new Cell(5, 67, 0));
        rig.tick();
        assertEquals(0, rig.motor.steps.size());
    }

    @Test
    void aCutInCellsSomebodyTakesMeanwhileIsStoppedAndWhatItBrokeIsRecorded() {
        NavRig rig = walled(true);
        Set<Cell> theirs = new HashSet<>();
        GoToAction walk = toTheStep(rig, theirs, false);
        assertEquals(1, rig.motor.steps.size());
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of(WALL_HIGH));
        rig.tick();
        assertTrue(rig.motor.cancels.isEmpty(), "nobody's cells");
        theirs.addAll(List.of(WALL_LOW, WALL_HIGH));
        rig.tick();
        assertEquals(List.of(Following.TAKEN), rig.motor.cancels.subList(0, 1));
        assertEquals(Following.TAKEN, rig.named("native_step_failed").get(0).fields().get("reason"));
        assertEquals(0, (int) rig.named("plan_accepted").get(1).fields().get("excluded"), "the edge is not at fault");
        assertEquals(Map.of(WALL_HIGH, STONE), walk.outcome().broken());
        assertEquals(walk.outcome().broken(), walk.broken(), "the action says what the walk broke");
    }

    @Test
    void aCellSomebodyGaveUpIsCutAgain() {
        NavRig rig = walled(false);
        Set<Cell> theirs = new HashSet<>(List.of(WALL_LOW, WALL_HIGH));
        WalkRules rules = WalkRules.OPEN.withOthers(theirs::contains);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0), rules);
        rig.run(walk, 600);
        assertEquals(GoToAction.OTHERS_CELLS, walk.reason());
        theirs.clear();
        walk = rig.goTo(NavRig.standOn(8, 64, 0), rules);
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    @Test
    void eachBlockAStepBreaksIsProgressBeforeTheWholeStepIsConfirmed() {
        // A three-high wall cannot be stepped over: the step cuts through it, block by block. The body carries no
        // pickaxe, so each block takes a long while, and only the step's confirmation would come at the end.
        NavRig rig = walled(true);
        rig.block(5, 66, 0, STONE);
        GoToAction walk = toTheStep(rig);
        List<Cell> breaks = rig.motor.steps.get(0).breaks();
        assertTrue(breaks.size() >= 2, "a step of several breaks: " + breaks);
        long before = walk.advances();
        for (int i = 0; i < 50; i++) {
            rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of());
            rig.tick();
        }
        assertEquals(before, walk.advances(), "a step that has broken nothing yet has not advanced");
        for (int n = 1; n <= breaks.size(); n++) {
            for (int i = 0; i < 50; i++) {
                rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, List.of(), breaks.subList(0, n));
                rig.tick();
            }
            assertEquals(before + n, walk.advances(), "each break counts once, the ticks without a new one do not");
        }
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        assertEquals(0, rig.count("native_step_confirmed"), "the step itself is not confirmed yet");
    }

    @Test
    void eachBlockAStepPlacesIsProgressToo() {
        NavRig rig = walled(true);
        GoToAction walk = toTheStep(rig);
        long before = walk.advances();
        List<Cell> placed = List.of(new Cell(4, 66, 0), new Cell(4, 67, 0));
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, placed.subList(0, 1), List.of());
        rig.tick();
        rig.tick();
        assertEquals(before + 1, walk.advances());
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, placed, List.of());
        rig.tick();
        assertEquals(before + 2, walk.advances());
    }

    @Test
    void aStepOrderTheMotorRefusesIsReplannedAndEndsRefusedWhenNothingElseIsLeft() {
        NavRig rig = walled(true);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 4, List.of(), List.of());
        rig.scripted.refusal = "native_step_shape";
        rig.scripted.always = true;
        for (int i = 0; i < 10 && walk.status() == Action.Status.RUNNING; i++) rig.tick();
        assertEquals(GoToAction.REFUSED, walk.reason(), walk.detail());
        assertTrue(rig.motor.steps.size() >= 2, "the step was tried again once the exclusions were lifted");
        assertEquals("native_step_shape", rig.named("order_refused").get(0).fields().get("reason"));
        assertTrue(walk.detail().contains("native_step_shape"), walk.detail());
    }

    @Test
    void aStepOrderTheMotorRefusesOnceIsReplannedAndTheWalkGoesOn() {
        NavRig rig = walled(true);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 4, List.of(), List.of());
        rig.scripted.refusal = "native_step_shape";
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        assertEquals(1, rig.count("order_refused"));
    }

    @Test
    void aMotorThatDropsOurOrderIsReportedNotWaitedOn() {
        NavRig rig = NavRig.scripted().floor(0, 20, -1, 1, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.tick();
        rig.scripted.status = new MotorStatus(MotorStatus.Kind.ROUTE, "someone:else", MotorStatus.State.FOLLOWING, "", 1, List.of(), List.of());
        rig.tick();
        assertEquals(GoToAction.REFUSED, walk.reason());
        assertTrue(walk.detail().contains("motor_lost_order"), walk.detail());
    }

    @Test
    void aGapIsJumpedWithLeapOrdersAndTheWalkContinuesAfterIt() {
        NavRig rig = NavRig.walking().floor(0, 3, 0, 0, 64).floor(6, 10, 0, 0, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(9, 64, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(1, rig.motor.gaps.size());
        LeapOrder gap = rig.motor.gaps.get(0);
        assertEquals(new Spot(3, 64, 0), gap.source());
        assertEquals(new Spot(6, 64, 0), gap.target());
        NavRig.Event finished = rig.named("leap_finished").get(0);
        assertEquals(gap.id(), finished.fields().get("leap_id"));
        assertEquals("done", finished.fields().get("state"));
    }

    @Test
    void aFailedGapExcludesItsEdgeAndReplansInsteadOfEndingTheWalk() {
        NavRig rig = NavRig.scripted().floor(0, 3, 0, 0, 64).floor(6, 10, 0, 0, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(9, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 3, List.of(), List.of());
        rig.tick();
        assertEquals(1, rig.motor.gaps.size());
        rig.report(MotorStatus.Kind.LEAP, MotorStatus.State.NEEDS_REPLAN, "leap_deadline", 0, List.of(), List.of());
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status());
        assertEquals("needs_replan", rig.named("leap_finished").get(0).fields().get("state"));
        assertEquals("leap_deadline", rig.named("leap_finished").get(0).fields().get("reason"));
        assertEquals(1, (int) rig.named("plan_accepted").get(1).fields().get("excluded"));
    }

    @Test
    void aLeapOrderTheMotorRefusesEndsRefusedOnlyWhenNoOtherWayIsLeft() {
        NavRig rig = NavRig.scripted().floor(0, 3, 0, 0, 64).floor(6, 10, 0, 0, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(9, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 3, List.of(), List.of());
        rig.scripted.refusal = "leap_permission";
        rig.scripted.always = true;
        for (int i = 0; i < 10 && walk.status() == Action.Status.RUNNING; i++) rig.tick();
        assertEquals(GoToAction.REFUSED, walk.reason(), walk.detail());
        assertEquals("leap_permission", rig.named("order_refused").get(0).fields().get("reason"));
        assertTrue(rig.named("order_refused").size() >= 2, "tried again once the exclusion was lifted");
        assertTrue(walk.detail().contains("leap_permission"), walk.detail());
    }

    @Test
    void aLeapOrderTheMotorRefusesOnceIsReplannedAndTriedAgain() {
        NavRig rig = NavRig.scripted().floor(0, 3, 0, 0, 64).floor(6, 10, 0, 0, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(9, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 3, List.of(), List.of());
        rig.scripted.refusal = "leap_permission";
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        assertEquals(1, rig.count("order_refused"));
    }

    @Test
    void aGapWaitsWhileTheMotorRunsIt() {
        NavRig rig = NavRig.scripted().floor(0, 3, 0, 0, 64).floor(6, 10, 0, 0, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(9, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 3, List.of(), List.of());
        rig.tick();
        rig.report(MotorStatus.Kind.LEAP, MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of());
        for (int i = 0; i < 20; i++) rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status());
        assertEquals(1, rig.motor.gaps.size());
    }

    @Test
    void blocksTheWalkPlacedToBridgeAFallAreRecordedAsItsFootholds() {
        NavRig rig = NavRig.walking().floor(0, 3, 0, 0, 64).floor(8, 12, 0, 0, 64);
        rig.body.inventory(new Inventory(Map.of("minecraft:cobblestone", 64), 20));
        GoToAction walk = rig.goTo(NavRig.standOn(11, 64, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertFalse(walk.outcome().placed().isEmpty());
        for (Cell c : walk.outcome().placed()) assertEquals("minecraft:cobblestone", rig.world.state(c));
        assertTrue(rig.motor.steps.get(0).rules().allowPlace());
        assertTrue(rig.motor.steps.get(0).rules().materials().contains("minecraft:cobblestone"));
    }

    @Test
    void aStraightDropOffALadderBottomIsFollowedToTheFloor() {
        NavRig rig = NavRig.walking().floor(0, 8, 0, 0, 64);
        // A ladder hanging high on a wall: its bottom rung is three blocks above the floor, so the only
        // way down is the planner's let-go. It used to be reported unfollowable and the walk failed.
        for (int y = 67; y <= 69; y++) rig.block(5, y, 0, "minecraft:ladder[facing=west]");
        for (int y = 64; y <= 70; y++) rig.block(6, y, 0, STONE);
        rig.body.at(5.5, 69, 0.5);
        GoToAction walk = rig.goTo(NavRig.standOn(1, 64, 0));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail() + " events: " + rig.events);
        assertTrue(rig.named("route_edge_unfollowable").isEmpty(), "events: " + rig.events);
        boolean dropped = false;
        for (RouteOrder order : rig.motor.routes) {
            List<Spot> points = order.points();
            for (int i = 1; i < points.size(); i++) {
                Spot a = points.get(i - 1), b = points.get(i);
                if (a.x() == b.x() && a.z() == b.z() && a.y() - b.y() > 1) dropped = true;
            }
        }
        assertTrue(dropped, "the let-go was handed to the route motor");
    }

    /** Straight up on solid ground the first block goes down at once: nothing is walked or planned again first. */
    @Test
    void aSolidPillarTowerStartsAtOnce() {
        NavRig rig = NavRig.walking().floor(0, 0, 0, 0, 64);
        rig.body.inventory(new com.vulpine.mcb.core.body.Inventory(java.util.Map.of("minecraft:cobblestone", 8), 20));
        GoToAction walk = rig.goTo(NavRig.standOn(0, 68, 0));
        rig.tick();
        assertEquals(1, rig.motor.steps.size());
        assertEquals("pillar", rig.motor.steps.get(0).kind());
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(1, rig.count("plan_accepted"));
        assertEquals(4, rig.motor.steps.size());
    }
}
