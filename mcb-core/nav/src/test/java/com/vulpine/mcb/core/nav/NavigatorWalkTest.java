package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The ordinary walk: plan, follow, arrive or fail with a reason. */
class NavigatorWalkTest {
    private static final Cell SPOT = new Cell(8, 64, 0);

    private static NavRig flat() {
        return NavRig.walking().floor(0, 45, -3, 3, 64);
    }

    /** A stone block floating over the floor at x, 2 above head height of the walk, and the goal to break it. */
    private static Goal breakTarget(NavRig rig, int x) {
        rig.block(x, 66, 0, "minecraft:stone");
        return Goal.reachToBreak(new Cell(x, 66, 0));
    }

    @Test
    void aBreakGoalWhoseBlockIsAlreadyGoneIsDoneNotNoSpot() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(Goal.reachToBreak(new Cell(9, 66, 0)));
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(0, rig.count("plan_accepted"));
    }

    @Test
    void aBreakGoalWhoseBlockCollapsesMidWalkEndsDone() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(breakTarget(rig, 30));
        rig.stances.spots = List.of(new Cell(28, 64, 0));
        for (int i = 0; i < 20; i++) rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status());
        rig.block(30, 66, 0, "minecraft:air");
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    @Test
    void aPlaceGoalWhoseCellAlreadyHoldsTheStateIsDone() {
        NavRig rig = flat();
        rig.block(9, 66, 0, "minecraft:cobblestone");
        GoToAction walk = rig.goTo(Goal.reachToPlace(new Cell(9, 66, 0), "minecraft:cobblestone"));
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        GoToAction other = rig.goTo(Goal.reachToPlace(new Cell(9, 66, 0), "minecraft:stone"));
        rig.tick();
        assertEquals(Action.Status.FAILED, other.status(), "a different block there is still work to do");
    }

    @Test
    void aNoSpotFailureSaysWhyWithTheReachUnitsRefusalCounts() {
        NavRig rig = flat();
        rig.stances.refusals = new java.util.TreeMap<>(java.util.Map.of("no_line_of_sight", 27, "out_of_reach", 40));
        GoToAction walk = rig.goTo(breakTarget(rig, 9));
        rig.tick();
        assertEquals(GoToAction.NO_SPOT, walk.reason());
        assertTrue(walk.detail().contains("refusals=no_line_of_sight=27 out_of_reach=40"), walk.detail());
    }

    @Test
    void aFlatWalkToACellArrivesStandingInIt() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        assertTrue(rig.nav.busy());
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals("", walk.reason());
        assertEquals(new Cell(10, 64, 0), rig.pose().cell());
        assertFalse(rig.nav.busy());
        assertNull(walk.outcome().broken().get(new Cell(0, 0, 0)));
        assertEquals(1, walk.outcome().plans());
        assertEquals(10, walk.outcome().spot().x());
    }

    @Test
    void standingInAGoalCellAlreadyArrivesWithoutPlanning() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(NavRig.standOn(0, 64, 0));
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(0, rig.count("plan_accepted"));
        assertNull(walk.outcome().spot());
    }

    /** What can be reached from a stance is worked out from its centre: a walk that stops at the cell's edge stands elsewhere. */
    @Test
    void aStandOnWalkEndsAtTheCentreOfTheCellNotAtItsEdge() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(10.5, rig.pose().x(), Orders.CENTRE_RADIUS);
        assertEquals(0.5, rig.pose().z(), Orders.CENTRE_RADIUS);
    }

    @Test
    void aBodyOffTheCentreOfTheCellItIsToStandInStepsOntoIt() {
        NavRig rig = flat();
        rig.body.at(4.15, 64, 0.8);
        GoToAction walk = rig.goTo(NavRig.standOn(4, 64, 0));
        rig.run(walk, 100);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(4.5, rig.pose().x(), Orders.CENTRE_RADIUS);
        assertEquals(0.5, rig.pose().z(), Orders.CENTRE_RADIUS);
        assertEquals(1, rig.motor.routes.stream().filter(RouteOrder::centerOnly).count());
    }

    /** Pushed off the centre by another body, or a floor the motor will not centre on: it stands where it was asked to. */
    @Test
    void aBodyThatCannotBeCentredInItsCellHasStillArrived() {
        NavRig rig = NavRig.scripted().floor(0, 45, -3, 3, 64);
        rig.body.at(4.15, 64, 0.8);
        GoToAction walk = rig.goTo(NavRig.standOn(4, 64, 0));
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status());
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 1, List.of(), List.of());
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    @Test
    void aCentringThatPushedTheBodyOutOfItsCellIsNotAnArrival() {
        NavRig rig = NavRig.scripted().floor(0, 45, -3, 3, 64);
        rig.body.at(4.15, 64, 0.8);
        GoToAction walk = rig.goTo(NavRig.standOn(4, 64, 0));
        rig.tick();
        rig.body.at(3.8, 64, 0.8);
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 1, List.of(), List.of());
        rig.tick();
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
    }

    @Test
    void aNearWalkIsCutShortAsSoonAsTheBodyIsInTheRegion() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(Goal.near(new Cell(10, 64, 0), 2));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        NavRig.Event route = rig.named("native_route_finished").get(0);
        assertEquals("cancelled", route.fields().get("state"));
        assertEquals("arrived", route.fields().get("reason"));
    }

    @Test
    void theNearestGoalCellIsPlannedFirst() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(Goal.standOn(new Cell(20, 64, 0), new Cell(5, 64, 1)));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(new Cell(5, 64, 1), rig.pose().cell());
    }

    @Test
    void aStandableGoalCellIsTriedBeforeANearerOneThatIsInTheAir() {
        NavRig rig = flat();
        Cell air = new Cell(3, 67, 0), ground = new Cell(12, 64, 0);
        GoToAction walk = rig.goTo(Goal.standOn(air, ground));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(ground, rig.pose().cell());
        assertEquals(1, walk.outcome().plans());
    }

    @Test
    void aReachGoalWalksToTheOfferedSpotAndClaimsItWhileWalking() {
        NavRig rig = flat();
        rig.stances.spots = List.of(SPOT);
        rig.stances.reaches = (g, p) -> p.cell().equals(SPOT);
        GoToAction walk = rig.goTo(breakTarget(rig, 9));
        rig.tick();
        assertEquals("bot", rig.claims.owner(ClaimKey.stand(SPOT), rig.now).orElse(""));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(SPOT, walk.outcome().spot());
    }

    @Test
    void aReachGoalAlreadyInReachArrivesAtOnce() {
        NavRig rig = flat();
        rig.stances.reaches = (g, p) -> true;
        GoToAction walk = rig.goTo(breakTarget(rig, 2));
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(0, rig.motor.routes.size());
    }

    @Test
    void aReachGoalWithNoStandingSpotFailsNoSpot() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(breakTarget(rig, 9));
        rig.tick();
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.NO_SPOT, walk.reason());
    }

    @Test
    void aSpotThatCannotBeReachedFallsThroughToTheNextOne() {
        NavRig rig = flat();
        rig.floor(60, 62, 0, 0, 64);
        rig.stances.spots = List.of(new Cell(61, 64, 0), SPOT);
        rig.stances.reaches = (g, p) -> p.cell().equals(SPOT);
        GoToAction walk = rig.goTo(breakTarget(rig, 9));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(SPOT, walk.outcome().spot());
        assertEquals("", rig.claims.owner(ClaimKey.stand(new Cell(61, 64, 0)), rig.now).orElse(""));
    }

    @Test
    void whenEverySpotFailsTheLastFailureIsTheReason() {
        NavRig rig = flat();
        rig.floor(40, 42, 0, 0, 64);
        rig.stances.spots = List.of(new Cell(41, 64, 0), new Cell(42, 64, 0));
        GoToAction walk = rig.goTo(breakTarget(rig, 9));
        rig.run(walk, 600);
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertEquals(new Cell(42, 64, 0), walk.outcome().spot());
        assertEquals(2, rig.count("plan_accepted"));
        assertEquals("", rig.claims.owner(ClaimKey.stand(new Cell(42, 64, 0)), rig.now).orElse(""), "released on failure");
    }

    @Test
    void anOffCentreArrivalIsCentredOnceThenAcceptedWhenTheSpotWorks() {
        NavRig rig = flat();
        rig.stances.spots = List.of(SPOT);
        // Reaches only from the cell's exact centre: the route ends within 0.2 of it, not on it.
        rig.stances.reaches = (g, p) -> rig.motor.routes.stream().anyMatch(RouteOrder::centerOnly)
            && p.cell().equals(SPOT);
        GoToAction walk = rig.goTo(breakTarget(rig, 9));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertTrue(rig.motor.routes.stream().anyMatch(RouteOrder::centerOnly));
        assertEquals(0.05, rig.motor.routes.stream().filter(RouteOrder::centerOnly).findFirst().orElseThrow().arrivalRadius());
    }

    @Test
    void aSpotThatStillFailsAfterCentringIsGivenUp() {
        NavRig rig = flat();
        rig.stances.spots = List.of(SPOT);
        GoToAction walk = rig.goTo(breakTarget(rig, 9));
        rig.run(walk, 400);
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertEquals(1, rig.motor.routes.stream().filter(RouteOrder::centerOnly).count(), "centred once, not again");
    }

    /**
     * A scripted walk to (8,64,0) whose one route window the motor has just reported done while the
     * body is still in the air over the goal cell (it came over the top of a climb and has not landed).
     */
    private static NavRig finishedInTheAir(GoToAction[] walk) {
        NavRig rig = NavRig.scripted().floor(0, 12, 0, 0, 64);
        walk[0] = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        assertEquals(1, rig.motor.routes.size(), "one window from the plan");
        rig.body.at(8.56, 64.6, 0.5).onGround(false);
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 9, List.of(), List.of());
        return rig;
    }

    /** Ticks once; a centring started for a body in the air is refused the way the route motor refuses it. */
    private static void tickAsTheMotor(NavRig rig) {
        int before = rig.motor.routes.size();
        rig.tick();
        if (rig.motor.routes.size() > before && rig.motor.routes.get(rig.motor.routes.size() - 1).centerOnly()
            && !rig.pose().onGround()) {
            rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_center_not_grounded", 0, List.of(), List.of());
        }
    }

    private static long centrings(NavRig rig) {
        return rig.motor.routes.stream().filter(RouteOrder::centerOnly).count();
    }

    @Test
    void aRouteThatEndsInTheAirOverTheGoalWaitsForTheLandingInsteadOfCentring() {
        GoToAction[] walk = new GoToAction[1];
        NavRig rig = finishedInTheAir(walk);
        for (int i = 0; i < 5; i++) {
            tickAsTheMotor(rig);
            assertEquals(Action.Status.RUNNING, walk[0].status(), walk[0].detail());
            assertEquals(0, centrings(rig), "no centring is ordered for a body in the air");
        }
        rig.body.at(8.56, 64, 0.5).onGround(true);
        tickAsTheMotor(rig);
        endsCentred(rig, walk[0]);
        assertFalse(walk[0].detail().contains("route_center_not_grounded"), walk[0].detail());
        assertEquals("", walk[0].outcome().motorReason());
    }

    @Test
    void aRouteThatEndsInAVineAboveSolidGroundWaitsForTheLanding() {
        GoToAction[] walk = new GoToAction[1];
        NavRig rig = finishedInTheAir(walk);
        rig.block(8, 64, 0, "minecraft:vine[north=true]");
        rig.body.at(8.53, 64.12, 0.13).onGround(false);

        tickAsTheMotor(rig);
        assertEquals(Action.Status.RUNNING, walk[0].status(), walk[0].detail());
        assertEquals(0, centrings(rig), "the vine can hold the body, but centring still requires ground contact");

        rig.body.at(8.56, 64, 0.08).onGround(true);
        tickAsTheMotor(rig);
        endsCentred(rig, walk[0]);
    }

    /** On the ground in the goal cell but beside its centre: the one centring is ordered now, and ends the walk. */
    private static void endsCentred(NavRig rig, GoToAction walk) {
        assertEquals(1, centrings(rig), "landed: centred once");
        rig.body.at(8.52, 64, 0.49);
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 1, List.of(), List.of());
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(1, centrings(rig));
    }

    /** A fractional y with nothing under it gives the planner a start it cannot stand on: plan from the ground only. */
    @Test
    void aBodyInAirPlansOnlyOnceItHasLanded() {
        NavRig rig = NavRig.scripted().floor(0, 12, 0, 0, 64);
        rig.body.at(0.5, 66.6, 0.5).onGround(false);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        for (int i = 0; i < 5; i++) rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        assertEquals(0, rig.count("plan_accepted"), "no plan is built for a body in the air");
        assertEquals(0, rig.motor.routes.size());
        rig.body.at(0.5, 64, 0.5).onGround(true);
        rig.tick();
        assertEquals(1, rig.count("plan_accepted"), "it plans the tick it has landed");
        assertEquals("0,64,0", rig.named("plan_accepted").get(0).fields().get("start"));
    }

    @Test
    void aBodyThatNeverLandsAfterItsRouteEndsIsStuckNotWaitedOnForever() {
        GoToAction[] walk = new GoToAction[1];
        NavRig rig = finishedInTheAir(walk);
        int ticks = 0;
        while (walk[0].status() == Action.Status.RUNNING && ticks < 1000) {
            tickAsTheMotor(rig);
            ticks++;
        }
        assertEquals(GoToAction.STUCK, walk[0].reason(), walk[0].detail());
        assertTrue(ticks <= NavClock.STUCK_TICKS + 1, "ended by the stuck clock after " + ticks + " ticks");
        assertEquals(0, centrings(rig));
    }

    @Test
    void aGroundedBodyNotYetArrivedAtTheEndOfItsRouteIsStillCentredOnce() {
        // Grounded in the goal cell but the goal is a reach spot that holds only from the centre:
        // see anOffCentreArrivalIsCentredOnceThenAcceptedWhenTheSpotWorks for the walking motor; here the end is scripted.
        NavRig rig = NavRig.scripted().floor(0, 12, 0, 0, 64);
        rig.stances.spots = List.of(SPOT);
        GoToAction walk = rig.goTo(breakTarget(rig, 9));
        rig.tick();
        rig.body.at(8.56, 64, 0.5).onGround(true);
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 9, List.of(), List.of());
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        assertEquals(1, centrings(rig), "a grounded body is centred at once");
    }

    @Test
    void routesAreHandedInWindowsOfAtMostThirtyTwoPointsEachStartingWhereTheLastEnded() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(NavRig.standOn(40, 64, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        List<RouteOrder> routes = rig.motor.routes;
        assertTrue(routes.size() >= 2, "a 40-block walk needs more than one window");
        for (RouteOrder r : routes) assertTrue(r.points().size() <= 32);
        for (int i = 1; i < routes.size(); i++) {
            List<Spot> prev = routes.get(i - 1).points();
            assertEquals(prev.get(prev.size() - 1), routes.get(i).points().get(0));
        }
        assertEquals(1, rig.count("plan_accepted"), "windows are cut from one plan");
    }

    @Test
    void routeOrderIdsAreSanitisedAndCountUp() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(NavRig.standOn(40, 64, 0));
        rig.run(walk, 600);
        String first = rig.motor.routes.get(0).id(), second = rig.motor.routes.get(1).id();
        assertTrue(first.matches("[A-Za-z0-9_.:-]{1,80}"));
        assertTrue(first.startsWith("bot:route:"));
        assertNotNull(second);
        assertFalse(first.equals(second));
    }

    @Test
    void aGoalNobodyCanWalkToFailsUnreachableAtOnceWithNoHoldTimer() {
        NavRig rig = NavRig.walking().floor(0, 3, -1, 1, 64).floor(8, 12, -1, 1, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        int ticks = rig.run(walk, 50);
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertTrue(ticks <= 2, "fails the tick the planner says so, took " + ticks);
        assertEquals(1, rig.count("plan_accepted"));
        assertEquals("unreachable", rig.named("plan_finished").get(0).fields().get("status"));
    }

    @Test
    void aMotorRefusalMeansTheMapWasWrongAboutOneSpotSoTheWalkReplansInsteadOfEnding() {
        NavRig rig = NavRig.scripted().floor(0, 20, -1, 1, 64);
        rig.scripted.refusal = "route_edge_permission";
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        for (int i = 0; i < 10 && rig.scripted.orders.size() < 2; i++) rig.tick();
        assertEquals(2, rig.scripted.orders.size(), "the refused order was replaced by a new one");
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        assertEquals(1, rig.count("order_refused"));
        assertEquals("route_edge_permission", rig.named("order_refused").get(0).fields().get("reason"));
        assertEquals(2, rig.count("plan_accepted"), "planned again over what the motor refused");
    }

    /** A hatch in the floor of a one-block corridor: the map reads it as ground, the motor refuses the way over it. */
    private static NavRig hatchCorridor(NavRig rig) {
        return rig.block(5, 63, 0, "minecraft:oak_trapdoor[half=bottom,open=false]");
    }

    @Test
    void aClosedTrapdoorOnTheRouteIsOpenedAndWalkedThrough() {
        NavRig rig = hatchCorridor(NavRig.walking().floor(0, 12, 0, 0, 64));
        rig.walking.refuseRoutesThrough(new Cell(5, 64, 0), "route_edge_permission", 1);
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(walk, 800);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(1, rig.count("order_refused"));
        NavRig.Event looked = rig.named("spot_looked").get(0);
        assertEquals("5,63,0", looked.fields().get("cell"));
        assertTrue(String.valueOf(looked.fields().get("state")).contains("oak_trapdoor"), looked.fields().toString());
        List<RouteOrder> routes = rig.motor.routes;
        assertTrue(routes.get(routes.size() - 1).points().stream().anyMatch(p -> p.x() == 5), "the way over the hatch was taken in the end");
        assertEquals(1, rig.count("spot_opened"), "a player opens a wooden hatch");
        assertEquals(0, rig.count("spot_cleared"), "and does not break it");
        assertEquals("minecraft:oak_trapdoor[half=bottom,open=false]", rig.world.state(new Cell(5, 63, 0)),
            "the hatch is still there: opening is the body's use, not a cut");
    }

    @Test
    void anIronTrapdoorNobodyOpensByHandIsStillCutNotOpened() {
        NavRig rig = NavRig.walking().floor(0, 12, 0, 0, 64).block(5, 63, 0, "minecraft:iron_trapdoor[half=bottom,open=false]");
        rig.walking.refuseRoutesThrough(new Cell(5, 64, 0), "route_edge_permission", 1);
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(walk, 800);
        assertEquals(0, rig.count("spot_opened"));
        assertEquals(1, rig.count("spot_looked"));
    }

    @Test
    void aRefusedSpotThatCannotBeClearedIsRoutedAround() {
        NavRig rig = hatchCorridor(NavRig.walking().floor(0, 12, -2, 2, 64));
        rig.walking.refuseRoutesThrough(new Cell(5, 64, 0), "route_edge_permission", Integer.MAX_VALUE);
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(walk, 800);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(2, rig.count("order_refused"), "refused, the hatch is left to be opened and refused again, then the way round was taken");
        assertTrue(rig.motor.routes.stream().skip(2).noneMatch(r -> r.points().stream().anyMatch(p -> p.x() == 5 && p.z() == 0)));
    }

    @Test
    void aGoalWhoseOnlyWayCanNeitherBeClearedNorAvoidedEndsNamingTheSpot() {
        NavRig rig = hatchCorridor(NavRig.walking().floor(0, 12, 0, 0, 64));
        rig.walking.refuseRoutesThrough(new Cell(5, 64, 0), "route_edge_permission", Integer.MAX_VALUE);
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        int ticks = rig.run(walk, 800);
        assertEquals(GoToAction.REFUSED, walk.reason());
        assertTrue(ticks < 20, "ends as soon as nothing is left to try, took " + ticks);
        assertTrue(walk.detail().contains("route_edge_permission at 5,63,0 minecraft:oak_trapdoor"), walk.detail());
    }

    @Test
    void aBodyBuriedWithNoToolsDigsOutByHand() {
        NavRig rig = NavRig.walking().floor(-4, 8, -4, 4, 64);
        // Sealed in under dirt and stone, with open ground beyond.
        rig.world.fill(new com.vulpine.mcb.core.world.Box(new Cell(-3, 64, -3), new Cell(3, 65, 3)), "minecraft:stone");
        rig.world.fill(new com.vulpine.mcb.core.world.Box(new Cell(-3, 66, -3), new Cell(3, 67, 3)), "minecraft:dirt");
        rig.world.set(new Cell(0, 64, 0), "minecraft:air");
        rig.world.set(new Cell(0, 65, 0), "minecraft:air");
        assertEquals(0, rig.body.inventory().counts().size(), "empty hands");
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertFalse(rig.motor.steps.isEmpty(), "it cut its way out");
        assertTrue(rig.motor.steps.stream().allMatch(s -> s.tools().isEmpty()), "every cut was made with the hand");
    }

    @Test
    void aBodyBuriedUnderACapWithNoToolsDigsUpByHand() {
        NavRig rig = NavRig.walking().floor(-4, 8, -4, 4, 64);
        // Sealed in a pocket under a 2-thick dirt and stone cap, goal on top.
        rig.world.fill(new com.vulpine.mcb.core.world.Box(new Cell(-3, 64, -3), new Cell(3, 65, 3)), "minecraft:stone");
        rig.world.fill(new com.vulpine.mcb.core.world.Box(new Cell(-3, 66, -3), new Cell(3, 67, 3)), "minecraft:dirt");
        rig.world.set(new Cell(0, 64, 0), "minecraft:air");
        rig.world.set(new Cell(0, 65, 0), "minecraft:air");
        assertEquals(0, rig.body.inventory().counts().size(), "empty hands");
        GoToAction walk = rig.goTo(NavRig.standOn(2, 68, 0));
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertFalse(rig.motor.steps.isEmpty(), "it cut its way up");
        assertTrue(rig.motor.steps.stream().allMatch(s -> s.tools().isEmpty()), "every cut was made with the hand");
    }

    @Test
    void slicedPlanningTakesSeveralTicksWithoutMovingAndThenWalks() {
        NavRig rig = NavRig.walking().floor(0, 45, -30, 30, 64);
        // A wall with one gap at the far side makes the search flood the near side first.
        java.util.Set<Cell> wall = new java.util.HashSet<>();
        for (int z = -30; z <= 29; z++) {
            rig.block(20, 64, z, "minecraft:stone").block(20, 65, z, "minecraft:stone");
            wall.add(new Cell(20, 64, z));
            wall.add(new Cell(20, 65, z));
        }
        // Protected, or the default walk would simply cut through it.
        rig.deadline = 0;
        GoToAction walk = rig.goTo(NavRig.standOn(40, 64, 0), WalkRules.OPEN.withProtected(wall));
        rig.tick();
        rig.tick();
        assertEquals(0, rig.motor.routes.size(), "still searching after two slices");
        assertEquals(0.5, rig.pose().x());
        rig.run(walk, 800);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(1, rig.count("plan_accepted"));
        assertEquals(1, rig.count("plan_finished"));
        assertTrue((int) rig.named("plan_finished").get(0).fields().get("expanded") > 63);
    }

    @Test
    void goToDuringAWalkCancelsTheOldActionAndStartsTheNew() {
        NavRig rig = flat();
        GoToAction first = rig.goTo(NavRig.standOn(30, 64, 0));
        for (int i = 0; i < 10; i++) rig.tick();
        GoToAction second = rig.goTo(NavRig.standOn(5, 64, 2));
        assertEquals(Action.Status.FAILED, first.status());
        assertEquals(GoToAction.CANCELLED, first.reason());
        assertEquals(Action.Status.RUNNING, second.status());
        assertTrue(rig.motor.cancels.contains(GoToAction.CANCELLED));
        rig.run(second, 400);
        assertEquals(Action.Status.DONE, second.status());
        assertEquals(new Cell(5, 64, 2), rig.pose().cell());
    }

    @Test
    void cancelEndsTheWalkAndStopsTheMotorAndDoesNothingWhenIdle() {
        NavRig rig = flat();
        rig.nav.cancel();
        GoToAction walk = rig.goTo(NavRig.standOn(30, 64, 0));
        for (int i = 0; i < 5; i++) rig.tick();
        rig.nav.cancel();
        assertEquals(GoToAction.CANCELLED, walk.reason());
        assertFalse(rig.nav.busy());
        assertFalse(rig.motor.cancels.isEmpty());
        double x = rig.pose().x();
        rig.tick();
        assertEquals(x, rig.pose().x(), "nothing drives the body after cancel");
    }

    @Test
    void eventsCarryTheirFields() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(walk, 400);
        NavRig.Event accepted = rig.named("plan_accepted").get(0);
        assertEquals("bot:plan:1", accepted.fields().get("plan_id"));
        assertEquals("0,64,0", accepted.fields().get("start"));
        assertEquals("10,64,0", accepted.fields().get("goal"));
        assertEquals(10000, accepted.fields().get("node_limit"));
        assertEquals(true, accepted.fields().get("edits"), "every walk may break: the body always has hands");
        assertEquals(0, accepted.fields().get("excluded"));
        NavRig.Event finished = rig.named("plan_finished").get(0);
        assertEquals("bot:plan:1", finished.fields().get("plan_id"));
        assertEquals("reached", finished.fields().get("status"));
        assertTrue((int) finished.fields().get("length") >= 11);
        NavRig.Event route = rig.named("native_route_finished").get(0);
        // A cell to stand in is walked to its centre, the window's last point.
        assertEquals("done", route.fields().get("state"));
        assertEquals("", route.fields().get("reason"));
        assertEquals(rig.motor.routes.get(0).id(), route.fields().get("route_id"));
        NavRig.Event done = rig.named("walk_finished").get(0);
        assertEquals(true, done.fields().get("ok"));
        assertEquals("arrived", done.fields().get("why"));
        assertEquals(walk.detail(), done.fields().get("detail"));
        assertEquals(1, rig.count("walk_finished"));
    }

    @Test
    void aWindowTheMotorFinishedIsReportedDone() {
        NavRig rig = flat();
        rig.run(rig.goTo(NavRig.standOn(40, 64, 0)), 600);
        NavRig.Event route = rig.named("native_route_finished").get(0);
        assertEquals("done", route.fields().get("state"));
        assertEquals("", route.fields().get("reason"));
    }

    @Test
    void aFailedWalkReportsOkFalseAndTheReason() {
        NavRig rig = NavRig.walking().floor(0, 3, -1, 1, 64).floor(8, 12, -1, 1, 64);
        rig.run(rig.goTo(NavRig.standOn(10, 64, 0)), 20);
        NavRig.Event done = rig.named("walk_finished").get(0);
        assertEquals(false, done.fields().get("ok"));
        assertEquals("unreachable", done.fields().get("why"));
    }

    @Test
    void theRulesAreTheRunningWalksAndEndWithIt() {
        NavRig rig = flat();
        WalkRules rules = WalkRules.OPEN.withKeepShut(Set.of(new Cell(1, 64, 1)));
        assertEquals(WalkRules.OPEN, rig.nav.rules());
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0), rules);
        assertEquals(rules, rig.nav.rules());
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(Set.of(new Cell(1, 64, 1)), rig.motor.routes.get(0).keepShut());
        assertEquals(WalkRules.OPEN, rig.nav.rules());
        assertEquals("bot", rig.nav.bodyId());
    }

    @Test
    void everyEventOfAWalkCarriesItsPurpose() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0), WalkRules.OPEN.withPurpose("pickup"));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals("pickup", rig.named("plan_accepted").get(0).fields().get("purpose"));
        assertEquals("pickup", rig.named("plan_finished").get(0).fields().get("purpose"));
        assertEquals("pickup", rig.named("walk_finished").get(0).fields().get("purpose"));
    }

    @Test
    void aCancelledWalkEndsUnderItsOwnPurposeAndAnUntaggedOneHasNone() {
        NavRig rig = flat();
        GoToAction chest = rig.goTo(NavRig.standOn(30, 64, 0), WalkRules.OPEN.withPurpose("chest"));
        for (int i = 0; i < 5; i++) rig.tick();
        GoToAction build = rig.goTo(NavRig.standOn(10, 64, 0), WalkRules.OPEN.withPurpose("build"));
        assertEquals(Action.Status.FAILED, chest.status());
        assertEquals("chest", rig.named("walk_finished").get(0).fields().get("purpose"));
        rig.run(build, 400);
        assertEquals("build", rig.named("walk_finished").get(1).fields().get("purpose"));
        GoToAction plain = rig.goTo(NavRig.standOn(2, 64, 0));
        rig.run(plain, 400);
        assertEquals(Action.Status.DONE, plain.status(), plain.detail());
        assertFalse(rig.named("walk_finished").get(2).fields().containsKey("purpose"));
        assertFalse(rig.named("plan_accepted").getLast().fields().containsKey("purpose"));
    }

    @Test
    void theNextWalkStartsWithItsOwnRulesNotTheLastOnes() {
        NavRig rig = NavRig.walking().floor(0, 10, 0, 0, 64);
        Set<Cell> wall = Set.of(new Cell(5, 64, 0), new Cell(5, 65, 0));
        wall.forEach(c -> rig.block(c.x(), c.y(), c.z(), "minecraft:stone"));
        GoToAction kept = rig.goTo(NavRig.standOn(8, 64, 0), WalkRules.OPEN.withProtected(wall));
        rig.run(kept, 600);
        assertEquals(Action.Status.FAILED, kept.status());
        GoToAction free = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.run(free, 600);
        assertEquals(Action.Status.DONE, free.status(), free.detail());
        assertFalse(free.outcome().broken().isEmpty());
    }

    @Test
    void aNearGoalEndsAtTheFirstCellInsideTheRadiusWithOnePlan() {
        NavRig rig = flat();
        Goal.Near near = Goal.near(new Cell(20, 64, 0), 3);
        GoToAction walk = rig.goTo(near);
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        Cell end = rig.pose().cell();
        assertTrue(near.contains(end), end.text());
        assertTrue(end.x() <= 18, "it does not walk on to the centre: " + end.text());
        assertEquals(end, walk.outcome().spot());
        assertEquals(1, walk.outcome().plans());
    }

    @Test
    void aNearGoalWhoseCentreNobodyCanStandInIsStillReached() {
        NavRig rig = flat();
        rig.block(20, 64, 0, "minecraft:chest");
        GoToAction walk = rig.goTo(Goal.near(new Cell(20, 64, 0), 2));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(walk.outcome().broken().isEmpty());
    }

    @Test
    void aBodyInsideTheRadiusAlreadyArrivesWithoutPlanning() {
        NavRig rig = flat();
        GoToAction walk = rig.goTo(Goal.near(new Cell(2, 64, 0), 4));
        rig.tick();
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(0, rig.count("plan_accepted"));
        assertEquals(new Cell(0, 64, 0), walk.outcome().spot());
    }

    @Test
    void aNearGoalWithNoWayInsideIsUnreachableAndHasNoSpot() {
        NavRig rig = NavRig.walking().floor(0, 3, -1, 1, 64).floor(20, 24, -1, 1, 64);
        GoToAction walk = rig.goTo(Goal.near(new Cell(22, 64, 0), 2));
        rig.run(walk, 60);
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertNull(walk.outcome().spot());
    }

    /** The feet are half a block under the stance (it was a slab, say): the centring fails and the walk is planned again. */
    @Test
    void aStanceTheFeetAreNotLevelWithDoesNotHoldTheWalkUp() {
        NavRig rig = NavRig.scripted().floor(0, 12, 0, 0, 64);
        rig.stances.spots = List.of(SPOT, new Cell(7, 64, 0));
        GoToAction walk = rig.goTo(breakTarget(rig, 9));
        rig.tick();
        rig.body.at(7.5, 63.5, 0.5).onGround(true);
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 8, List.of(), List.of());
        rig.tick();
        assertEquals(1, centrings(rig));
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 1, List.of(), List.of());
        rig.body.at(7.5, 64, 0.5);
        rig.tick();
        assertEquals(Action.Status.RUNNING, walk.status(), walk.detail());
        assertEquals(2, rig.count("plan_accepted"), "on to the other stand");
        assertEquals("8,64,0", rig.named("plan_accepted").get(1).fields().get("goal"));
    }
}
