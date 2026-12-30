package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A walk whose place moves (a player walked on): the same walk goes on to the new one. */
class NavigatorRedirectTest {
    private static Goal.Near near(int x) {
        return Goal.near(new Cell(x, 64, 0), 1);
    }

    @Test
    void aRunningWalkEndsAtTheNewPlaceWithoutStoppingOnTheWay() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        GoToAction walk = rig.goTo(near(10));
        for (int i = 0; i < 8; i++) rig.tick();
        assertTrue(rig.nav.redirect(near(20)));
        assertEquals(1, rig.count("plan_accepted"), "nothing happens outside the tick");
        rig.tick();
        assertEquals(2, rig.count("plan_accepted"));
        assertEquals(2, rig.motor.routes.size(), "the new route is out in the tick the old one ends");
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(near(20).contains(rig.pose().cell()));
        assertEquals(near(20), walk.goal());
    }

    @Test
    void theNewestPlaceCounts() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        GoToAction walk = rig.goTo(near(10));
        rig.tick();
        rig.nav.redirect(near(20));
        rig.nav.redirect(near(15));
        rig.run(walk, 600);
        assertTrue(near(15).contains(rig.pose().cell()));
        assertEquals(2, rig.count("plan_accepted"));
    }

    @Test
    void aWalkRedirectedToWhereItStandsHasArrived() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        GoToAction walk = rig.goTo(near(30));
        rig.tick();
        rig.nav.redirect(near(0));
        rig.run(walk, 100);
        assertEquals(Action.Status.DONE, walk.status());
        assertTrue(near(0).contains(rig.pose().cell()));
    }

    @Test
    void onlyAWalkToANearPlaceIsRedirected() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        assertFalse(rig.nav.redirect(near(5)), "nothing walks");
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0));
        rig.tick();
        assertFalse(rig.nav.redirect(near(20)));
        rig.run(walk, 300);
        assertEquals(new Cell(8, 64, 0), rig.pose().cell());
        assertFalse(rig.nav.redirect(near(20)), "that walk is over");
    }

    @Test
    void aBlockHalfBrokenIsFinishedFirst() {
        NavRig rig = NavRig.scripted().floor(0, 20, 0, 0, 64);
        rig.world.fill(new Box(new Cell(5, 64, 0), new Cell(5, 66, 0)), "minecraft:stone");
        rig.world.fill(new Box(new Cell(0, 64, 1), new Cell(20, 72, 1)), "minecraft:bedrock");
        rig.world.fill(new Box(new Cell(0, 64, -1), new Cell(20, 72, -1)), "minecraft:bedrock");
        rig.goTo(near(10));
        rig.tick();
        rig.report(MotorStatus.Kind.ROUTE, MotorStatus.State.DONE, "", 4, List.of(), List.of());
        rig.tick();
        assertEquals(1, rig.motor.steps.size());
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.FOLLOWING, "", 0, List.of(), List.of());
        rig.nav.redirect(near(15));
        for (int i = 0; i < 5; i++) rig.tick();
        assertEquals(1, rig.count("plan_accepted"), "the step is still running");
        assertTrue(rig.motor.cancels.isEmpty());
        StepOrder step = rig.motor.steps.get(0);
        step.breaks().forEach(c -> rig.world.set(c, "minecraft:air"));
        rig.report(MotorStatus.Kind.STEP, MotorStatus.State.DONE, "", 0, List.of(), List.copyOf(step.breaks()));
        rig.tick();
        rig.tick();
        assertEquals(1, rig.count("native_step_confirmed"));
        assertEquals(2, rig.count("plan_accepted"));
    }

    @Test
    void aSearchUnderWayIsFinishedFirst() {
        NavRig rig = NavRig.walking().floor(0, 150, -3, 3, 64);
        rig.deadline = 0; // 63 nodes a tick: two ticks are not enough to reach 130
        GoToAction walk = rig.goTo(near(130));
        rig.tick();
        assertEquals(0, rig.count("plan_finished"), "still searching");
        rig.nav.redirect(near(134));
        rig.tick();
        assertEquals(1, rig.count("plan_accepted"), "the search goes on");
        rig.run(walk, 3000);
        assertTrue(near(134).contains(rig.pose().cell()), walk.detail());
    }

    @Test
    void theOldGoalsFinishedSearchIsNotAdoptedByTheNewGoal() {
        NavRig rig = NavRig.walking().floor(0, 150, -3, 3, 64);
        rig.deadline = 0; // 63 nodes a tick: the search to the old place is still running when the player moves on
        GoToAction walk = rig.goTo(near(70));
        rig.tick();
        assertEquals(0, rig.count("plan_finished"), "still searching");
        assertTrue(rig.nav.redirect(near(130)));
        while (rig.count("plan_accepted") < 2 && rig.now < 200) rig.tick();
        assertEquals(2, rig.count("plan_accepted"));
        assertEquals("130,64,0", rig.named("plan_accepted").get(1).fields().get("goal"));
        assertTrue(rig.motor.routes.isEmpty(), "the route found for the old place was handed to the motor: " + rig.motor.routes);
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(near(130), walk.goal());
        assertTrue(near(130).contains(rig.pose().cell()));
    }

    /** A walk along a long floor with 63 nodes a tick, a few steps on its way to 70. */
    private static NavRig onTheWayTo70() {
        NavRig rig = NavRig.walking().floor(0, 150, -3, 3, 64);
        rig.deadline = 0;
        rig.goTo(near(70));
        while (rig.pose().x() < 5 && rig.now < 400) rig.tick();
        assertTrue(rig.pose().x() >= 5, "under way");
        return rig;
    }

    @Test
    void theBodyWalksOnWhileTheWayToTheNewPlaceIsSearched() {
        NavRig rig = onTheWayTo70();
        assertTrue(rig.nav.redirect(near(130)));
        for (int i = 0; i < 12; i++) {
            double before = rig.pose().x();
            rig.tick();
            assertTrue(rig.pose().x() > before, "stood still " + i + " ticks after the redirect at " + before);
        }
        assertTrue(rig.motor.cancels.isEmpty(), "stopped: " + rig.motor.cancels);
        assertEquals(1, rig.count("route_turned"));
        while (rig.nav.busy() && rig.now < 3000) rig.tick();
        assertTrue(near(130).contains(rig.pose().cell()));
        assertEquals(1, rig.count("route_prefetch_adopted"));
        assertEquals(1, rig.count("plan_accepted"), "no search the body had to stand and wait for");
    }

    @Test
    void aPlaceBehindTheBodyIsPlannedFromWhereItStands() {
        NavRig rig = onTheWayTo70();
        while (rig.pose().x() < 40) rig.tick();
        rig.nav.redirect(near(0));
        rig.tick();
        assertEquals(0, rig.count("route_turned"));
        assertEquals(List.of("redirected"), rig.motor.cancels);
        double furthest = rig.pose().x() + 1.5;
        while (rig.nav.busy() && rig.now < 3000) {
            rig.tick();
            assertTrue(rig.pose().x() <= furthest, "walked on away from the new place: " + rig.pose().x());
        }
        assertTrue(near(0).contains(rig.pose().cell()));
    }

    @Test
    void aPlaceThatKeepsMovingNeverPutsOffTheTurn() {
        NavRig rig = onTheWayTo70();
        int place = 90;
        rig.nav.redirect(near(place));
        rig.tick();
        double turnBy = rig.pose().x() + 10;
        while (rig.count("route_prefetch_adopted") == 0 && rig.now < 1000) {
            if (rig.now % 5 == 0) rig.nav.redirect(near(++place));
            rig.tick();
            assertTrue(rig.pose().x() <= turnBy, "the old route is walked past the turn: " + rig.pose().x());
        }
        assertTrue(rig.count("route_prefetch_adopted") > 0);
        while (rig.nav.busy() && rig.now < 4000) rig.tick();
        assertTrue(near(place).contains(rig.pose().cell()));
    }

    /** A wall ahead with its only end far to one side, so the way to the place leads away from it first; the search takes many ticks. */
    private static NavRig behindAWall() {
        NavRig rig = NavRig.walking().floor(-4, 150, -24, 24, 64);
        rig.world.fill(new Box(new Cell(4, 64, -24), new Cell(4, 72, 20)), "minecraft:bedrock");
        rig.deadline = 0;
        return rig;
    }

    @Test
    void aPlaceThatMovesFasterThanTheSearchDoesNotKeepTheBodyStanding() {
        NavRig rig = behindAWall();
        int place = 12;
        rig.goTo(near(place));
        double x = rig.pose().x(), z = rig.pose().z();
        int still = 0, longest = 0;
        while (rig.now < 500) {
            if (rig.now % 5 == 0 && place < 100) rig.nav.redirect(near(++place));
            rig.tick();
            boolean moved = Math.hypot(rig.pose().x() - x, rig.pose().z() - z) > 0.01;
            still = moved ? 0 : still + 1;
            longest = Math.max(longest, still);
            x = rig.pose().x();
            z = rig.pose().z();
        }
        assertTrue(longest <= 60, "stood still for " + longest + " ticks, at " + rig.pose() + " after " + rig.count("plan_accepted") + " searches");
        while (rig.nav.busy() && rig.now < 6000) rig.tick();
        assertTrue(near(place).contains(rig.pose().cell()), "at " + rig.pose());
    }

    @Test
    void whatTheMotorProvedBadStaysExcluded() {
        NavRig rig = NavRig.walking().floor(0, 45, -3, 3, 64);
        rig.walking.failNextRouteAt(3, "route_step_deadline");
        GoToAction walk = rig.goTo(near(12));
        while (rig.count("plan_accepted") < 2) rig.tick();
        rig.nav.redirect(near(24));
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        List<NavRig.Event> plans = rig.named("plan_accepted");
        assertEquals(3, plans.size());
        assertEquals(1, plans.get(2).fields().get("excluded"));
    }
}
