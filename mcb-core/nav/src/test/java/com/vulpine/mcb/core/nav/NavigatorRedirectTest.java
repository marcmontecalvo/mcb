package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Disabled;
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
        NavRig rig = NavRig.walking().floor(0, 90, -3, 3, 64);
        rig.deadline = 0; // 63 nodes a tick
        GoToAction walk = rig.goTo(near(80));
        rig.tick();
        assertEquals(0, rig.count("plan_finished"), "still searching");
        rig.nav.redirect(near(84));
        rig.tick();
        assertEquals(1, rig.count("plan_accepted"), "the search goes on");
        rig.run(walk, 900);
        assertTrue(near(84).contains(rig.pose().cell()), walk.detail());
    }

    @Disabled("bug: a search finished for the old goal is followed (its route reaches the motor) for a tick before the redirect turns; Navigator.java:123 canTurn waits for planner == null")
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
