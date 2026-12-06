package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * What a walk may and may not do on its own account: what it remembers (nothing from the walk before), what it
 * builds with (only what the body carries, the stack it holds most of first), and which clock runs it.
 */
class NavigatorWalkPolicyTest {
    private static final String DIRT = "minecraft:dirt", COBBLE = "minecraft:cobblestone", STONE = "minecraft:stone";

    /** Floor at x 0..3 and 8..12 with a four-wide gap between: crossing it takes blocks. */
    private static NavRig gap() {
        return NavRig.walking().floor(0, 3, 0, 0, 64).floor(8, 12, 0, 0, 64);
    }

    private static Abilities carrying(Map<String, Integer> items) {
        return Abilities.of(ReachFixtures.blocks(), new Inventory(items, 36), Map.of());
    }

    // --- fresh state per walk ---

    @Test
    void aWalkKeepsItsOwnFailedEdgesAndItsOwnClock() {
        Walk first = new Walk(NavRig.standOn(10, 64, 0), WalkRules.OPEN);
        first.edges.exclude(new Node(1, 64, 0), new Node(2, 64, 0));
        first.clock.start(0, new FakeBody(0.5, 64, 0.5).pose());
        first.clock.moved(500);
        Walk second = new Walk(NavRig.standOn(10, 64, 0), WalkRules.OPEN);
        assertNotSame(first.edges, second.edges);
        assertNotSame(first.clock, second.clock);
        assertFalse(second.edges.any(), "an edge the last walk proved bad is not held against this one");
        assertTrue(first.edges.any());
    }

    @Test
    void aWalkAfterOneThatHadToExcludeAnEdgePlansWithNothingExcluded() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        rig.walking.failNextRouteAt(3, "route_no_progress");
        GoToAction first = rig.goTo(NavRig.standOn(14, 64, 0));
        rig.run(first, 600);
        assertEquals(Action.Status.DONE, first.status(), first.detail());
        assertEquals(1, rig.named("plan_accepted").get(1).fields().get("excluded"), "the first walk excluded the edge");
        int plans = rig.named("plan_accepted").size();
        GoToAction second = rig.goTo(NavRig.standOn(2, 64, 0));
        rig.run(second, 600);
        assertEquals(Action.Status.DONE, second.status(), second.detail());
        assertEquals(0, rig.named("plan_accepted").get(plans).fields().get("excluded"), "the next walk starts with a clean slate");
    }

    // --- what the body remembers across walks ---

    @Test
    void anEdgeThatFailedOnOneWalkIsADearerEdgeOnTheNext() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        rig.walking.failNextRouteAt(3, "route_no_progress");
        GoToAction first = rig.goTo(NavRig.standOn(14, 64, 0));
        rig.run(first, 600);
        assertEquals(Action.Status.DONE, first.status(), first.detail());
        List<Spot> failed = rig.motor.routes.get(0).points().subList(2, 4);
        GoToAction back = rig.goTo(NavRig.standOn(0, 64, 0));
        rig.run(back, 600);
        assertEquals(Action.Status.DONE, back.status(), back.detail());

        int plans = rig.named("plan_accepted").size(), routes = rig.motor.routes.size();
        GoToAction again = rig.goTo(NavRig.standOn(14, 64, 0));
        rig.run(again, 600);
        assertEquals(Action.Status.DONE, again.status(), again.detail());
        Map<String, Object> plan = rig.named("plan_accepted").get(plans).fields();
        assertEquals(0, plan.get("excluded"), "nothing is banned on a new walk");
        assertEquals(1, plan.get("remembered"), "the edge the body failed on is remembered");
        for (RouteOrder r : rig.motor.routes.subList(routes, rig.motor.routes.size())) {
            assertFalse(Collections.indexOfSubList(r.points(), failed) >= 0, "the route goes round the edge it failed on: " + r.points());
        }
    }

    @Test
    void anEdgeThatFailedAndWasThenWalkedIsForgiven() {
        // One block wide: the failed edge is the only way, so the walk tries it again and gets through.
        NavRig rig = NavRig.walking().floor(0, 20, 0, 0, 64);
        rig.walking.failNextRouteAt(3, "route_no_progress");
        GoToAction first = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(first, 600);
        assertEquals(Action.Status.DONE, first.status(), first.detail());
        assertEquals(1, rig.named("plan_accepted").get(1).fields().get("remembered"), "the failure was remembered");

        GoToAction back = rig.goTo(NavRig.standOn(0, 64, 0));
        rig.run(back, 600);
        assertEquals(Action.Status.DONE, back.status(), back.detail());
        int plans = rig.named("plan_accepted").size();
        GoToAction again = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(again, 600);
        assertEquals(Action.Status.DONE, again.status(), again.detail());
        assertEquals(0, rig.named("plan_accepted").get(plans).fields().get("remembered"), "walked safely since: forgiven");
    }

    @Test
    void aWalkStartedLongAfterAnotherEndedIsNotStuckAtOnce() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        GoToAction first = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(first, 400);
        assertEquals(Action.Status.DONE, first.status(), first.detail());
        rig.now += 10 * NavClock.NO_GAIN_TICKS;
        GoToAction second = rig.goTo(NavRig.standOn(30, 64, 0));
        rig.run(second, 600);
        assertEquals(Action.Status.DONE, second.status(), "the old walk's clock was not carried over: " + second.detail());
    }

    // --- nothing to place ---

    @Test
    void aBodyWithNothingToPlaceTakesNoRouteThatNeedsABlock() {
        NavRig rig = gap();
        assertTrue(rig.body.inventory().counts().isEmpty(), "empty hands");
        GoToAction walk = rig.goTo(NavRig.standOn(11, 64, 0));
        int ticks = rig.run(walk, 100);
        assertEquals(GoToAction.UNREACHABLE, walk.reason(), walk.detail());
        assertTrue(ticks <= 2, "no partial route to try: " + ticks);
        assertTrue(rig.motor.routes.isEmpty(), "it did not set off toward the gap: " + rig.motor.routes);
        assertTrue(rig.motor.steps.isEmpty());
        assertTrue(walk.outcome().placed().isEmpty());
        assertEquals(0.5, rig.pose().x(), "it stayed where it was");
    }

    @Test
    void theSameGapIsBridgedOnceTheBodyCarriesBlocks() {
        NavRig rig = gap();
        rig.body.inventory(new Inventory(Map.of(DIRT, 16), 36));
        GoToAction walk = rig.goTo(NavRig.standOn(11, 64, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertFalse(walk.outcome().placed().isEmpty());
    }

    @Test
    void blocksTheOwnerReservesAreNotBlocksTheWalkMayPlace() {
        NavRig rig = gap();
        rig.body.inventory(new Inventory(Map.of(DIRT, 16), 36));
        GoToAction walk = rig.goTo(NavRig.standOn(11, 64, 0), WalkRules.OPEN.withReserved(Map.of(DIRT, 16)));
        rig.run(walk, 100);
        assertEquals(GoToAction.UNREACHABLE, walk.reason(), walk.detail());
        assertTrue(walk.outcome().placed().isEmpty());
        assertEquals(0, rig.named("plan_accepted").get(0).fields().get("place_supply"));
    }

    @Test
    void aGoalStraightUpWithNothingToPlaceFailsAtOnce() {
        NavRig rig = NavRig.walking().floor(-4, 4, -4, 4, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(0, 70, 0));
        int ticks = rig.run(walk, 100);
        assertEquals(Action.Status.FAILED, walk.status());
        assertEquals(GoToAction.UNREACHABLE, walk.reason(), walk.detail());
        assertTrue(ticks <= 2, "took " + ticks);
        assertTrue(rig.motor.routes.isEmpty() && rig.motor.steps.isEmpty());
    }

    @Test
    void aGoalStraightUpIsPillaredToWhenTheBodyCarriesBlocks() {
        NavRig rig = NavRig.walking().floor(-4, 4, -4, 4, 64);
        rig.body.inventory(new Inventory(Map.of(DIRT, 16), 36));
        GoToAction walk = rig.goTo(NavRig.standOn(0, 68, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertFalse(walk.outcome().placed().isEmpty());
    }

    // --- which blocks it builds with ---

    @Test
    void theStackHeldMostOfIsSpentFirstAndTiesGoByName() {
        assertEquals(List.of(COBBLE, DIRT), carrying(Map.of(DIRT, 10, COBBLE, 30)).materials());
        assertEquals(List.of(DIRT, COBBLE), carrying(Map.of(DIRT, 30, COBBLE, 10)).materials());
        assertEquals(List.of(COBBLE, DIRT), carrying(Map.of(DIRT, 12, COBBLE, 12)).materials());
    }

    @Test
    void theSpareStackIsOnlyUsedAfterTheBestOneRunsOut() {
        NavRig rig = gap();
        rig.body.inventory(new Inventory(Map.of(DIRT, 4, COBBLE, 40), 36));
        GoToAction walk = rig.goTo(NavRig.standOn(11, 64, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertFalse(walk.outcome().placed().isEmpty());
        assertEquals(List.of(COBBLE, DIRT), rig.motor.steps.get(0).rules().materials(), "the big stack first, the spare behind it");
        for (Cell c : walk.outcome().placed()) assertEquals(COBBLE, rig.world.state(c));
    }

    @Test
    void thingsThatAreNotFootholdsAreNeverBuiltWith() {
        Abilities a = carrying(Map.of("minecraft:chest", 20, "minecraft:iron_ore", 20, "minecraft:sand", 20,
            "minecraft:diamond_block", 20, "minecraft:raw_iron", 20, "minecraft:white_shulker_box", 1,
            "minecraft:stick", 20, DIRT, 3));
        assertEquals(List.of(DIRT), a.materials());
        assertEquals(3, a.solids());
    }

    @Test
    void scaffoldingIsUsedOnlyWhenItIsCarried() {
        Abilities none = carrying(Map.of(DIRT, 5));
        assertEquals(0, none.scaffolding());
        Abilities some = carrying(Map.of(DIRT, 5, ItemIds.SCAFFOLDING, 7));
        assertEquals(7, some.scaffolding());
        assertEquals(List.of(DIRT), some.materials(), "scaffolding is not one of the solids");
        assertEquals(5, some.solids());
        assertTrue(carrying(Map.of(ItemIds.SCAFFOLDING, 7)).mayPlace());
        assertFalse(carrying(Map.of()).mayPlace());
    }

    @Test
    void aWalkWithoutScaffoldingNeverOffersTheMotorScaffolding() {
        NavRig rig = gap();
        rig.body.inventory(new Inventory(Map.of(DIRT, 16), 36));
        rig.run(rig.goTo(NavRig.standOn(11, 64, 0)), 900);
        assertFalse(rig.motor.steps.isEmpty());
        for (StepOrder s : rig.motor.steps) {
            assertFalse(s.rules().materials().contains(ItemIds.SCAFFOLDING), s.rules().materials().toString());
            assertTrue(s.scaffold().isEmpty());
        }
        assertFalse(rig.world.state(new Cell(5, 64, 0)).contains("scaffolding"));
        assertFalse(rig.world.state(new Cell(6, 64, 0)).contains("scaffolding"));
    }

    @Test
    void aBodyCarryingScaffoldingMayBuildWithItButNothingElseIsConjured() {
        NavRig rig = gap();
        rig.body.inventory(new Inventory(Map.of(ItemIds.SCAFFOLDING, 16), 36));
        GoToAction walk = rig.goTo(NavRig.standOn(11, 64, 0));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(rig.motor.steps.stream().anyMatch(s -> s.rules().materials().contains(ItemIds.SCAFFOLDING)));
    }

    // --- one clock over all the stands ---

    private static Cell hanging(NavRig rig, int x) {
        rig.block(x, 66, 0, STONE);
        return new Cell(x, 66, 0);
    }

    @Test
    void aBodyThatArrivesAtAStandThatCannotSeeTheTargetWalksOnToTheNextOne() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        Cell hidden = new Cell(4, 64, 0), seen = new Cell(20, 64, 0);
        rig.stances.spots = List.of(hidden, seen);
        rig.stances.reaches = (g, p) -> p.cell().equals(seen);
        GoToAction walk = rig.goTo(Goal.reachToBreak(hanging(rig, 21)));
        int ticks = rig.run(walk, 1500);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(seen, walk.outcome().spot());
        assertTrue(rig.named("plan_accepted").size() >= 2, "planned again after the first stand turned out blind");
        assertEquals(ticks, walk.outcome().ticks(), 1, "one walk, one clock, over every stand it tried");
    }

    @Test
    void whenNoStandSeesTheTargetTheWalkEndsInsteadOfWanderingBetweenThem() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        rig.stances.spots = List.of(new Cell(4, 64, 0), new Cell(20, 64, 0));
        rig.stances.reaches = (g, p) -> false;
        GoToAction walk = rig.goTo(Goal.reachToBreak(hanging(rig, 21)));
        int ticks = rig.run(walk, 3000);
        assertEquals(Action.Status.FAILED, walk.status());
        assertTrue(ticks < NavClock.NO_GAIN_TICKS, "ended on what it learned, not on the clock: " + ticks);
    }
}
