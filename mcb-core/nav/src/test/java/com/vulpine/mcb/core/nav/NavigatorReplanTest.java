package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.body.Inventory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the navigator does when the motor says needs_replan, when the world changes, and when the walk goes nowhere. */
class NavigatorReplanTest {
    private static NavRig wide() {
        return NavRig.walking().floor(0, 45, -3, 3, 64);
    }

    private static int excludedInPlan(NavRig rig, int plan) {
        return (int) rig.named("plan_accepted").get(plan).fields().get("excluded");
    }

    private static Entity cloud(double x) {
        return new Entity("breath", Entity.HARMFUL_CLOUD, x, 64, 0.5, 5, 0.5, null, false, false);
    }

    private static boolean through(NavRig rig, int route, int x) {
        return rig.motor.routes.get(route).points().stream().anyMatch(p -> (int) Math.floor(p.x()) == x && Math.abs(p.z()) <= 2);
    }

    @Test
    void aWalkIsPlannedRoundABreathCloud() {
        NavRig rig = NavRig.walking().floor(0, 20, -9, 9, 64);
        rig.entities.add(cloud(8.5));
        GoToAction walk = rig.goTo(NavRig.standOn(14, 64, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertFalse(through(rig, 0, 8), "round it");
        assertEquals(1, rig.count("plan_accepted"));
    }

    @Test
    void aBreathCloudThatLandsOnTheWayIsPlannedRoundOnce() {
        NavRig rig = NavRig.walking().floor(0, 20, -9, 9, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(14, 64, 0));
        while (rig.motor.routes.isEmpty() && rig.now < 100) rig.tick();
        rig.tick();
        rig.entities.add(cloud(8.5));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertTrue(rig.motor.cancels.contains("harmful_cloud"), rig.motor.cancels::toString);
        assertEquals(2, rig.count("plan_accepted"));
        assertFalse(through(rig, rig.motor.routes.size() - 1, 8), "round it");
    }

    @Test
    void aCloudThatFillsTheOnlyWayIsRunThrough() {
        NavRig rig = NavRig.walking().floor(0, 20, 0, 0, 64);
        rig.entities.add(cloud(8.5));
        GoToAction walk = rig.goTo(NavRig.standOn(14, 64, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertFalse(rig.motor.cancels.contains("harmful_cloud"), "the plan knew of it");
    }

    @ParameterizedTest
    @ValueSource(strings = {"route_no_progress", "route_step_deadline", "route_swept_geometry_unknown_or_unsafe",
        "route_drop_requires_water", "route_target_unknown_or_changed"})
    void aMotorFailureThatBlamesTheEdgeExcludesItFromTheNextPlan(String reason) {
        NavRig rig = wide();
        rig.walking.failNextRouteAt(3, reason);
        GoToAction walk = rig.goTo(NavRig.standOn(14, 64, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(2, rig.count("plan_accepted"));
        assertEquals(0, excludedInPlan(rig, 0));
        assertEquals(1, excludedInPlan(rig, 1));
        assertEquals(reason, walk.outcome().motorReason());
        assertEquals(1, walk.outcome().replans());
        NavRig.Event failed = rig.named("native_route_finished").get(0);
        assertEquals("needs_replan", failed.fields().get("state"));
        assertEquals(reason, failed.fields().get("reason"));
    }

    @Test
    void theMotorsDetailOfAFailedRouteIsLoggedWithItAndAnUndetailedEndCarriesNone() {
        NavRig rig = wide();
        String detail = "site=swim step=3 from=2,64,0 to=3,64,0 at=2.50,64.00,0.50 v=0.00,0.00 grounded=false wet=true";
        rig.walking.failNextRouteAt(3, "route_swept_geometry_unknown_or_unsafe", detail);
        GoToAction walk = rig.goTo(NavRig.standOn(14, 64, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        List<NavRig.Event> ends = rig.named("native_route_finished");
        assertEquals(detail, ends.get(0).fields().get("detail"));
        assertTrue(ends.size() >= 2, ends.toString());
        assertFalse(ends.get(ends.size() - 1).fields().containsKey("detail"), "the replanned route ended with nothing to tell");
    }

    @ParameterizedTest
    @ValueSource(strings = {"route_center_not_grounded", "route_start_displaced", "route_unexpected_fall",
        "threat_reflex", "cancelled:something", "route_drop_hurts"})
    void anyOtherMotorFailureIsAPlainReplanThatExcludesNothing(String reason) {
        NavRig rig = wide();
        rig.walking.failNextRouteAt(3, reason);
        GoToAction walk = rig.goTo(NavRig.standOn(14, 64, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(2, rig.count("plan_accepted"));
        assertEquals(0, excludedInPlan(rig, 1));
    }

    @Test
    void aBodyInTheWayOfAnEdgeThatMadeNoProgressIsNotTheEdgesFault() {
        NavRig rig = NavRig.walking().floor(0, 12, 0, 0, 64);
        rig.entities.add(new Entity("u1", "minecraft:cow", 3.5, 64, 0.5, .9, 1.4, null, false, false));
        rig.walking.failNextRouteAt(3, "route_no_progress");
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(2, rig.count("plan_accepted"), "a plain replan: the only way is still open");
        assertEquals(0, excludedInPlan(rig, 1));
    }

    @Test
    void theSameFailureWithNobodyInTheWayDoesExcludeTheEdge() {
        NavRig rig = NavRig.walking().floor(0, 12, 0, 0, 64);
        rig.entities.add(new Entity("u1", "minecraft:cow", 3.5, 64, 4.5, .9, 1.4, null, false, false));
        rig.walking.failNextRouteAt(3, "route_no_progress");
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.run(walk, 600);
        assertEquals(1, excludedInPlan(rig, 1));
    }

    @Test
    void whenExcludingLeavesNoWayTheExclusionsAreClearedOnceAndThePlanTriedAgain() {
        NavRig rig = NavRig.scripted().floor(0, 12, 0, 0, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 1, List.of(), List.of());
        rig.tick();
        // plan 2 died (the only edge was excluded), the exclusions were cleared, plan 3 found the way again.
        assertEquals(3, rig.count("plan_accepted"));
        assertEquals("unreachable", rig.named("plan_finished").get(1).fields().get("status"));
        assertEquals(2, rig.motor.routes.size());
        assertEquals(Action.Status.RUNNING, walk.status());
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.NEEDS_REPLAN, "route_no_progress", 1, List.of(), List.of());
        rig.tick();
        // The same edge failed again after the clear: nothing left to try.
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertEquals(4, rig.count("plan_accepted"));
    }

    @Test
    void aBlockPlacedAheadOfTheBodyCancelsTheRouteAndReplansInTheNextTick() {
        NavRig rig = wide();
        GoToAction walk = rig.goTo(NavRig.standOn(20, 64, 0));
        for (int i = 0; i < 20; i++) rig.tick();
        long cancels = rig.motor.cancels.size();
        rig.block(12, 64, 0, "minecraft:stone");
        rig.tick();
        assertEquals(cancels + 1, rig.motor.cancels.size());
        assertEquals("world_changed", rig.motor.cancels.get(rig.motor.cancels.size() - 1));
        assertEquals(2, rig.count("plan_accepted"), "replanned in the same tick the change was seen");
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        for (RouteOrder r : rig.motor.routes.subList(1, rig.motor.routes.size())) {
            assertTrue(r.points().stream().noneMatch(p -> p.x() == 12 && p.z() == 0), "walks around the new block");
        }
    }

    /**
     * A teammate's block next to the way still to walk is checked against the edges it touches: when every one of them
     * still holds, the route goes on (3-bot house-large run 20261217T233231740225Z stopped 181 walks for "world_changed").
     */
    @Test
    void aBlockBesideTheRouteThatLeavesItWalkableKeepsTheRoute() {
        NavRig rig = wide();
        GoToAction walk = rig.goTo(NavRig.standOn(20, 64, 0));
        for (int i = 0; i < 20; i++) rig.tick();
        long cancels = rig.motor.cancels.size();
        rig.block(12, 64, 1, "minecraft:stone");
        rig.tick();
        assertEquals(cancels, rig.motor.cancels.size(), "nothing to cancel: the route still holds");
        assertEquals(1, rig.count("route_change"));
        NavRig.Event change = rig.named("route_change").get(0);
        assertEquals(true, change.fields().get("kept"));
        assertEquals("holds", change.fields().get("why"));
        assertEquals(1, change.fields().get("cells"));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(1, rig.count("plan_accepted"));
    }

    @Test
    void theFloorDugOutAheadOfTheBodyBreaksTheRouteAndItIsPlannedAgain() {
        NavRig rig = wide();
        GoToAction walk = rig.goTo(NavRig.standOn(20, 64, 0));
        for (int i = 0; i < 20; i++) rig.tick();
        rig.block(12, 63, 0, "minecraft:air");
        rig.tick();
        assertEquals("world_changed", rig.motor.cancels.get(rig.motor.cancels.size() - 1));
        assertEquals(2, rig.count("plan_accepted"));
        NavRig.Event change = rig.named("route_change").get(0);
        assertEquals(false, change.fields().get("kept"));
        assertEquals("edge", change.fields().get("why"));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
    }

    @Test
    void aChangeBesideOrBehindTheBodyOrFarFromTheRouteDoesNotReplan() {
        NavRig rig = wide();
        GoToAction walk = rig.goTo(NavRig.standOn(20, 64, 0));
        for (int i = 0; i < 20; i++) rig.tick();
        rig.block(10, 64, 3, "minecraft:stone");
        rig.block(1, 64, 0, "minecraft:stone");
        rig.block(15, 80, 0, "minecraft:stone");
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(1, rig.count("plan_accepted"));
        assertEquals(0, rig.count("route_change"), "nothing next to the way still to walk: nothing to check");
    }

    @Test
    void aDoorSwingingNextToTheRouteIsNotAChangeButAnyOtherBlockThereIsChecked() {
        NavRig rig = wide();
        rig.block(12, 64, 1, "minecraft:oak_door[facing=north,half=lower,open=false]");
        GoToAction walk = rig.goTo(NavRig.standOn(20, 64, 0));
        for (int i = 0; i < 20; i++) rig.tick();
        rig.block(12, 64, 1, "minecraft:oak_door[facing=north,half=lower,open=true]");
        rig.tick();
        assertEquals(0, rig.count("route_change"), "the motor opens doors on the way; that is not a new world");
        rig.block(12, 64, 1, "minecraft:stone");
        rig.tick();
        assertEquals(1, rig.count("route_change"));
        assertEquals(1, rig.count("plan_accepted"), "stone beside the line leaves the route as it was");
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
    }

    @Test
    void aChangeNearAnExcludedEdgeFreesItForTheNextPlan() {
        NavRig rig = wide();
        rig.walking.failNextRouteAt(3, "route_no_progress");
        GoToAction walk = rig.goTo(NavRig.standOn(20, 64, 0));
        for (int i = 0; i < 60 && rig.count("plan_accepted") < 2; i++) rig.tick();
        assertEquals(2, rig.count("plan_accepted"));
        assertEquals(1, excludedInPlan(rig, 1));
        rig.block(3, 66, 0, "minecraft:glass");
        rig.tick();
        assertEquals(3, rig.count("plan_accepted"));
        assertEquals(0, excludedInPlan(rig, 2), "the change may be what made the edge fail: try it again");
        assertEquals("freed", rig.named("route_change").get(0).fields().get("why"));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
    }

    @Test
    void anUnloadedCellNextToAnExcludedEdgeDoesNotFreeIt() {
        NavRig rig = wide();
        rig.walking.failNextRouteAt(3, "route_no_progress");
        GoToAction walk = rig.goTo(NavRig.standOn(20, 64, 0));
        for (int i = 0; i < 60 && rig.count("plan_accepted") < 2; i++) rig.tick();
        assertEquals(1, excludedInPlan(rig, 1));
        // The chunk unloads: the cell reads unknown, which says nothing about why the edge failed.
        rig.nav.onChange(new Cell(3, 66, 0), "minecraft:air", null);
        rig.block(15, 64, 0, "minecraft:stone"); // another reason to replan
        for (int i = 0; i < 60 && rig.count("plan_accepted") < 3; i++) rig.tick();
        assertEquals(3, rig.count("plan_accepted"));
        assertEquals(1, excludedInPlan(rig, 2), "an unloaded cell is not a changed block: the edge stays out");
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
    }

    /** A wall across a wide floor with its only gap far off: the search runs out of nodes long before it finds the way round. */
    @Test
    void anIncompleteSearchPlansAgainWhenTheTerrainChangedUnderItsRoute() {
        NavRig rig = NavRig.walking().floor(0, 120, -130, 130, 64);
        rig.world.fill(new com.vulpine.mcb.core.world.Box(new Cell(60, 64, -130), new Cell(60, 66, 129)), "minecraft:bedrock");
        GoToAction walk = rig.goTo(NavRig.standOn(110, 64, 0));
        while (rig.motor.routes.isEmpty() && rig.now < 400) rig.tick();
        assertEquals("incomplete", rig.named("plan_finished").get(0).fields().get("status"));
        assertEquals(1, rig.count("partial_route"));
        assertEquals(1, rig.count("plan_accepted"));
        RouteOrder first = rig.motor.routes.get(0);
        Spot ahead = first.points().get(first.points().size() / 2);
        rig.block((int) ahead.x(), 65, (int) ahead.z(), "minecraft:stone");
        rig.tick();
        assertEquals("world_changed", rig.motor.cancels.get(rig.motor.cancels.size() - 1));
        assertEquals(2, rig.count("plan_accepted"), "the search that ran out is made again on the changed terrain");
        for (int i = 0; i < 400 && rig.count("plan_finished") < 2; i++) rig.tick();
        NavRig.Event again = rig.named("plan_finished").get(1);
        assertEquals(rig.named("plan_accepted").get(1).fields().get("plan_id"), again.fields().get("plan_id"));
        assertTrue((int) again.fields().get("expanded") > 0, "a whole new search, not the old result handed back");
        assertEquals(Action.Status.RUNNING, walk.status(), "the walk went on with the new search, it did not end on the old one");
    }

    @Test
    void theSupplyOfEachPlanIsWhatTheBodyHoldsThen() {
        NavRig rig = wide();
        rig.body.inventory(new Inventory(Map.of("minecraft:cobblestone", 4), 20));
        rig.walking.failNextRouteAt(3, "threat_reflex");
        GoToAction walk = rig.goTo(NavRig.standOn(20, 64, 0));
        for (int i = 0; i < 60 && rig.count("plan_accepted") < 1; i++) rig.tick();
        assertEquals(4, rig.named("plan_accepted").get(0).fields().get("place_supply"));
        // Five more blocks are picked up on the way before the motor fails the route.
        rig.body.inventory(new Inventory(Map.of("minecraft:cobblestone", 9), 20));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(2, rig.count("plan_accepted"));
        assertEquals(9, rig.named("plan_accepted").get(1).fields().get("place_supply"), "the pickups count, nothing is debited twice");
    }

    @Test
    void aRouteReplannedOverAndOverToTheSameWayDoesNotRestartTheNoGainClock() {
        NavRig rig = NavRig.scripted().floor(0, 20, -1, 1, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(15, 64, 0));
        rig.tick();
        for (int i = 0; i < 1500 && walk.status() == Action.Status.RUNNING; i++) {
            // The body wobbles inside its cell; the motor asks for a replan every 40 ticks and gets the same route back.
            rig.body.at(i % 10 < 5 ? 0.3 : 0.9, 64, 0.5);
            boolean replan = i % 40 == 39;
            rig.report(MotorStatus.Kind.ROUTE, replan ? MotorStatus.State.NEEDS_REPLAN : MotorStatus.State.FOLLOWING,
                replan ? "threat_reflex" : "", 1, List.of(), List.of());
            rig.tick();
        }
        assertTrue(rig.count("plan_accepted") > 10, "replanned " + rig.count("plan_accepted") + " times");
        assertEquals(GoToAction.NO_PROGRESS, walk.reason());
        assertTrue(rig.now >= 1199 && rig.now <= 1260, "ended at tick " + rig.now);
    }

    @Test
    void aBlockPlacedWhileThePlanWasSearchingIsNotWalkedIntoOnTheOldMap() {
        NavRig rig = NavRig.walking().floor(0, 200, -3, 3, 64);
        rig.deadline = 0; // 63 expansions a tick: the search spans several ticks
        GoToAction walk = rig.goTo(NavRig.standOn(190, 64, 0));
        rig.tick();
        assertEquals(0, rig.motor.routes.size(), "still searching");
        rig.block(2, 64, 0, "minecraft:stone");
        rig.block(2, 65, 0, "minecraft:stone");
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(rig.motor.routes.get(0).points().stream().noneMatch(p -> p.x() == 2 && p.z() == 0),
            "the first piece handed to the motor was planned over the wall that was not there");
    }

    /** A one-block corridor with something at (5,64,0) the map reads as air: the motor fails every route over it. */
    private static NavRig hiddenIn(String state) {
        NavRig rig = NavRig.walking().floor(0, 12, 0, 0, 64);
        Cell spot = new Cell(5, 64, 0);
        rig.block(5, 64, 0, state);
        rig.unseen.add(spot);
        return rig;
    }

    @Test
    void aSpotThatKeepsFailingIsLookedAtAndClearedOrAvoided() {
        NavRig rig = hiddenIn("minecraft:dirt");
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(walk, 1500);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        NavRig.Event looked = rig.named("spot_looked").get(0);
        assertEquals("5,64,0", looked.fields().get("cell"));
        assertEquals("minecraft:dirt", looked.fields().get("state"));
        assertTrue(walk.outcome().broken().containsKey(new Cell(5, 64, 0)), "cut with the hand, what is there was dirt");
        assertEquals(1, rig.count("spot_cleared"));
        assertTrue(rig.motor.steps.stream().allMatch(s -> s.tools().isEmpty()));
    }

    @Test
    void aSpotThatCanNeitherBeClearedNorAvoidedEndsTheWalkNamingIt() {
        NavRig rig = hiddenIn("minecraft:obsidian");
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        int ticks = rig.run(walk, 1500);
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertTrue(ticks < NavClock.STUCK_TICKS, "ended on what the walk learned, not on a clock: " + ticks);
        assertEquals(0, rig.count("spot_cleared"));
        assertTrue(walk.outcome().motorReason().endsWith(" at 5,64,0 minecraft:obsidian"), walk.outcome().motorReason());
        assertTrue(walk.detail().contains("5,64,0"), walk.detail());
    }

    @Test
    void aMotorThatNeverMovesEndsStuckAfterTwoHundredTicks() {
        NavRig rig = NavRig.scripted().floor(0, 20, -1, 1, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        for (int i = 0; i < 400 && walk.status() == Action.Status.RUNNING; i++) {
            rig.tick();
            rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.FOLLOWING, "", 1, List.of(), List.of());
        }
        assertEquals(GoToAction.STUCK, walk.reason());
        assertTrue(rig.now >= 199 && rig.now <= 203, "ended at tick " + rig.now);
    }

    @Test
    void aBodyThatWobblesWithoutGettingNearerEndsNoProgressAfterTwelveHundredTicks() {
        NavRig rig = NavRig.scripted().floor(0, 20, -1, 1, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(15, 64, 0));
        for (int i = 0; i < 1500 && walk.status() == Action.Status.RUNNING; i++) {
            rig.tick();
            rig.body.at(i % 10 < 5 ? 0.5 : 1.4, 64, 0.5);
            rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.FOLLOWING, "", 1, List.of(), List.of());
        }
        assertEquals(GoToAction.NO_PROGRESS, walk.reason());
        assertTrue(rig.now >= 1199 && rig.now <= 1205, "ended at tick " + rig.now);
    }

    @Test
    void reachingRoutePointsKeepsTheStuckClockFromFiring() {
        NavRig rig = NavRig.scripted().floor(0, 20, -1, 1, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(15, 64, 0));
        rig.tick();
        for (int i = 0; i < 1500 && walk.status() == Action.Status.RUNNING; i++) {
            // The motor advances a point every 100 ticks without the body moving.
            rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.FOLLOWING, "", 1 + i / 100, List.of(), List.of());
            rig.tick();
        }
        assertEquals(GoToAction.NO_PROGRESS, walk.reason(), "stuck stayed quiet; only the no-gain clock ended it");
    }
}
