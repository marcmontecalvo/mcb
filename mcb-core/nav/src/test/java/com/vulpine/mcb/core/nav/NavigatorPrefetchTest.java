package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Planning the next route while the body walks the one it has, as a driver's GPS does. House-large run
 * 20261218T232742729399Z: every partial route ended with the body standing still for the whole next search (4 s of a
 * 10000-node limit). A route that ends short of the goal (partial, cut, or at the edge of what is loaded) has its next
 * plan searched from its last node while it is walked, in the slices of the tick it would otherwise leave unused; at the
 * end of the route that plan is taken up where it got to instead of starting over. Python did the same
 * ({@code navigation_segmented.py} {@code _start_prefetch}, adopted when the route was used up, at 18450385^).
 */
class NavigatorPrefetchTest {
    private static final int SLICE = 63;

    /**
     * Walls across a wide floor every 20 blocks, each with its gap at the other side from the last: every search runs out
     * of nodes a wall or so on, so the walk goes as a string of partial routes, each one further on.
     */
    private static NavRig walled() {
        NavRig rig = NavRig.walking().floor(0, 200, -60, 60, 64);
        for (int x = 20; x <= 180; x += 20) {
            boolean even = (x / 20) % 2 == 0;
            rig.world.fill(new Box(new Cell(x, 64, even ? -60 : -45), new Cell(x, 66, even ? 45 : 60)), "minecraft:bedrock");
        }
        rig.deadline = 0; // 63 expansions a tick: the search spans many ticks
        return rig;
    }

    private static GoToAction walk(NavRig rig) {
        return rig.goTo(NavRig.standOn(195, 64, 0));
    }

    private static void until(NavRig rig, String event, long count, int max) {
        while (rig.count(event) < count && rig.now < max) rig.tick();
        assertEquals(count, rig.count(event), () -> event + " by tick " + max + ": " + rig.named("plan_finished"));
    }

    private static int[] column(String xyz) {
        String[] p = xyz.split(",");
        return new int[] {Integer.parseInt(p[0]), (int) Math.floor(Double.parseDouble(p[1])), Integer.parseInt(p[2])};
    }

    private static Object field(NavRig rig, String event, int at, String name) {
        return rig.named(event).get(at).fields().get(name);
    }

    @Test
    void thePartialRouteBeingWalkedHasItsNextPlanSearchedFromItsEndOnTheWay() {
        NavRig rig = walled();
        GoToAction walk = walk(rig);
        until(rig, "partial_route", 1, 600);
        until(rig, "route_prefetch_started", 1, 900);
        assertEquals(MotorStatus.State.FOLLOWING, rig.motor.status().state(), "it began while the body walked");
        assertEquals(1, rig.count("plan_accepted"), "the body waited on one search only");
        int[] start = column((String) field(rig, "route_prefetch_started", 0, "start"));
        assertTrue(start[0] > rig.pose().x() + 2, "from the far end of the route, not from the body: " + start[0]);
        assertEquals(Action.Status.RUNNING, walk.status());
    }

    @Test
    void atTheEndOfThePartialRouteThePlanSearchedOnTheWayIsTakenUpWhereItGotTo() {
        NavRig rig = walled();
        GoToAction walk = walk(rig);
        until(rig, "route_prefetch_started", 1, 900);
        String planId = (String) field(rig, "route_prefetch_started", 0, "plan_id");
        int[] start = column((String) field(rig, "route_prefetch_started", 0, "start"));
        int before = rig.motor.routes.size();
        while (rig.count("route_prefetch_adopted") == 0 && rig.now < 2000) {
            before = rig.motor.routes.size();
            rig.tick();
        }
        assertEquals(1, rig.count("route_prefetch_adopted"));
        long adoptedAt = rig.now;
        assertEquals(planId, field(rig, "route_prefetch_adopted", 0, "plan_id"));
        assertEquals(start[0], rig.pose().cell().x(), "taken up where it began");
        assertEquals(start[2], rig.pose().cell().z());
        int searched = (int) field(rig, "route_prefetch_adopted", 0, "expanded");
        assertTrue(searched > 0, "it had searched on the way");
        assertEquals(1, rig.count("plan_accepted"), "no search started over");
        while (rig.motor.routes.size() == before && rig.now < adoptedAt + 400) rig.tick();
        assertTrue(rig.motor.routes.size() > before, "it walked on");
        long waited = rig.now - adoptedAt;
        List<NavRig.Event> finished = rig.named("plan_finished").stream()
            .filter(e -> planId.equals(e.fields().get("plan_id"))).toList();
        assertEquals(1, finished.size(), () -> rig.named("plan_finished").toString());
        int total = (int) finished.get(0).fields().get("expanded");
        long left = (total - searched + SLICE - 1) / SLICE;
        assertTrue(waited <= left + 2, "stood " + waited + " ticks for " + left + " ticks of search left (" + total
            + " expanded, " + searched + " on the way)");
        assertEquals(Action.Status.RUNNING, walk.status());
    }

    @Test
    void aRouteThatReachesItsGoalPlansNothingOnTheWay() {
        NavRig rig = NavRig.walking().floor(0, 60, -3, 3, 64);
        rig.deadline = 0;
        GoToAction walk = rig.goTo(NavRig.standOn(50, 64, 0));
        rig.run(walk, 2000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(0, rig.count("route_prefetch_started"));
    }

    @Test
    void aRedirectDropsThePlanSearchedOnTheWay() {
        NavRig rig = walled();
        GoToAction walk = rig.goTo(Goal.near(new Cell(195, 64, 0), 0));
        until(rig, "route_prefetch_started", 1, 900);
        String planId = (String) field(rig, "route_prefetch_started", 0, "plan_id");
        assertTrue(rig.nav.redirect(Goal.near(new Cell(30, 64, 40), 1)));
        rig.tick();
        assertEquals(1, rig.count("route_prefetch_dropped"));
        assertEquals(planId, field(rig, "route_prefetch_dropped", 0, "plan_id"));
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(0, rig.count("route_prefetch_adopted"));
    }

    @Test
    void aBodyNotAtTheEndOfItsRouteWhenItIsOverPlansAfreshFromWhereItIs() {
        NavRig rig = walled();
        GoToAction walk = walk(rig);
        until(rig, "route_prefetch_started", 1, 900);
        int[] end = column((String) field(rig, "route_prefetch_started", 0, "start"));
        while (rig.now < 2000 && !(rig.motor.status().state() == MotorStatus.State.DONE
            && rig.pose().cell().x() == end[0] && rig.pose().cell().z() == end[2])) rig.tick();
        rig.body.at(end[0] - 4.5, 64, end[2] + 6.5); // shoved off it as the route ended
        rig.tick();
        assertEquals(1, rig.count("route_prefetch_dropped"), () -> rig.named("route_prefetch_adopted").toString());
        assertEquals("off_route", field(rig, "route_prefetch_dropped", 0, "why"));
        assertEquals(0, rig.count("route_prefetch_adopted"));
        assertEquals(2, rig.count("plan_accepted"), "a fresh search from where the body is");
        int[] from = column((String) field(rig, "plan_accepted", 1, "start"));
        assertEquals(end[2] + 6, from[2]);
        assertEquals(Action.Status.RUNNING, walk.status());
    }

    @Test
    void aBlockThatBreaksThePlanSearchedOnTheWayIsCaughtWhenItIsTakenUp() {
        // The quiet walk: the routes walked before the plan searched on the way is taken up, and its first stretch.
        NavRig quiet = walled();
        walk(quiet);
        int before = 0;
        while (quiet.count("route_prefetch_adopted") == 0 && quiet.now < 2000) {
            before = quiet.motor.routes.size();
            quiet.tick();
        }
        List<Spot> walked = new ArrayList<>();
        quiet.motor.routes.subList(0, before).forEach(r -> walked.addAll(r.points()));
        List<Spot> next = quiet.motor.routes.get(before).points();
        Spot target = null;
        for (int i = 3; i < next.size() && target == null; i++) {
            Spot p = next.get(i);
            if (walked.stream().noneMatch(q -> Math.abs(Math.floor(q.x()) - Math.floor(p.x())) <= 2
                && Math.abs(Math.floor(q.z()) - Math.floor(p.z())) <= 2)) target = p;
        }
        assertTrue(target != null, "a point of the next route clear of the first: " + next);
        int x = (int) Math.floor(target.x()), z = (int) Math.floor(target.z());

        // The same walk, with the block set on that stretch once its search is over and before it is taken up: the
        // search never read it, so it is heard and the plan is asked what it broke.
        NavRig rig = walled();
        GoToAction walk = walk(rig);
        until(rig, "route_prefetch_started", 1, 900);
        String planId = (String) field(rig, "route_prefetch_started", 0, "plan_id");
        long searchedBy = rig.now + (PlanRequests.NODES_WITH_EDITS + SLICE - 1) / SLICE + 2
            + com.vulpine.mcb.body.RoutePlanner.FLOOD_MAX_SLICES;
        while (rig.now < searchedBy) rig.tick();
        assertEquals(0, rig.count("route_prefetch_adopted"), "still walking the first route");
        rig.block(x, 64, z, "minecraft:stone");
        rig.block(x, 65, z, "minecraft:stone");
        int routes = rig.motor.routes.size();
        while (rig.count("route_prefetch_adopted") == 0 && rig.now < 2000) {
            routes = rig.motor.routes.size();
            rig.tick();
        }
        assertEquals(1, rig.count("route_prefetch_adopted"));
        List<NavRig.Event> stale = rig.named("plan_stale").stream().filter(e -> planId.equals(e.fields().get("plan_id"))).toList();
        assertEquals(1, stale.size(), () -> rig.named("plan_stale") + " " + rig.named("route_change"));
        assertTrue(rig.motor.routes.size() > routes, "it walks up to the break");
        List<Spot> taken = rig.motor.routes.get(routes).points();
        assertTrue(taken.stream().noneMatch(p -> (int) Math.floor(p.x()) == x && (int) Math.floor(p.z()) == z),
            "none of it through the block");
        assertEquals(Action.Status.RUNNING, walk.status());
    }

    @Test
    void aBlockPastTheStretchTheMotorWalksCutsTheRouteThereAndTheBodyWalksOn() {
        NavRig rig = NavRig.walking().floor(0, 120, -3, 3, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(110, 64, 0));
        while (rig.motor.routes.isEmpty() && rig.now < 100) rig.tick();
        assertTrue(rig.motor.routes.get(0).points().size() <= RouteOrder.MAX_POINTS);
        rig.tick();
        rig.block(80, 64, 0, "minecraft:stone");
        rig.block(80, 65, 0, "minecraft:stone");
        rig.tick();
        assertFalse(rig.motor.cancels.contains("world_changed"), "the body walks on: " + rig.motor.cancels);
        assertEquals(MotorStatus.State.FOLLOWING, rig.motor.status().state());
        List<NavRig.Event> changes = rig.named("route_change");
        assertEquals(1, changes.size(), changes::toString);
        assertEquals("edge", changes.get(0).fields().get("why"));
        assertEquals(79, changes.get(0).fields().get("cut"));
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(rig.count("route_prefetch_started") >= 1, "the rest planned from the cut on the way");
        assertTrue(rig.motor.routes.stream().flatMap(r -> r.points().stream())
            .noneMatch(p -> (int) Math.floor(p.x()) == 80 && (int) Math.floor(p.z()) == 0), "none of it through the block");
    }

    @Test
    void aBlockInTheStretchTheMotorWalksStopsItAsEver() {
        NavRig rig = NavRig.walking().floor(0, 120, -3, 3, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(110, 64, 0));
        while (rig.motor.routes.isEmpty() && rig.now < 100) rig.tick();
        rig.tick();
        rig.block(12, 64, 0, "minecraft:stone");
        rig.block(12, 65, 0, "minecraft:stone");
        rig.tick();
        assertTrue(rig.motor.cancels.contains("world_changed"), () -> rig.motor.cancels + " " + rig.named("route_change"));
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }
}
