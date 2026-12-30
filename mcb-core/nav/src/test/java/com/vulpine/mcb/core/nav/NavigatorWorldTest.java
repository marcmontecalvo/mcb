package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Walks that depend on what else is in the world: other bodies, unloaded terrain, hostile mobs. */
class NavigatorWorldTest {
    private static NavRig wide() {
        return NavRig.walking().floor(0, 45, -3, 3, 64);
    }

    private static boolean passesThrough(NavRig rig, int x, int z) {
        return rig.motor.routes.stream().anyMatch(r -> r.points().stream().anyMatch(p -> p.x() == x && p.z() == z));
    }

    @Test
    void withNobodyAboutTheStraightLineIsTaken() {
        NavRig rig = wide();
        rig.run(rig.goTo(NavRig.standOn(12, 64, 0)), 400);
        assertTrue(passesThrough(rig, 6, 0));
    }

    @Test
    void aBodyStandingOnTheLineMakesTheRouteGoAround() {
        NavRig rig = wide();
        rig.entities.add(new Entity("u1", "minecraft:player", 6.5, 64, 0.5, .6, 1.8, "other", false, false));
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertTrue(!passesThrough(rig, 6, 0), "a detour is cheaper than waiting for them to move");
    }

    @Test
    void aStandAnotherBodyHasClaimedMakesTheRouteGoAround() {
        NavRig rig = wide();
        rig.claims.claim(ClaimKey.stand(new Cell(6, 64, 0)), "other", 0);
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
        assertTrue(!passesThrough(rig, 6, 0));
    }

    @Test
    void aCorridorWithABodyInItIsStillUsedBecauseBodiesAreCostsNotWalls() {
        NavRig rig = NavRig.walking().floor(0, 12, 0, 0, 64);
        rig.entities.add(new Entity("u1", "minecraft:player", 6.5, 64, 0.5, .6, 1.8, "other", false, false));
        GoToAction walk = rig.goTo(NavRig.standOn(10, 64, 0));
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
    }

    @Test
    void aGoalBeyondLoadedTerrainIsWalkedInSegmentsAsMoreLoads() {
        NavRig rig = NavRig.walking().floor(0, 80, -1, 1, 64);
        rig.loadedMaxX = 25;
        GoToAction walk = rig.goTo(NavRig.standOn(60, 64, 0));
        for (int i = 0; i < 1500 && walk.status() == Action.Status.RUNNING; i++) {
            if (rig.pose().x() > rig.loadedMaxX - 12) rig.loadedMaxX += 25;
            rig.tick();
        }
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(rig.named("plan_finished").stream().anyMatch(e -> e.fields().get("status").equals("segment")));
        assertTrue(rig.count("plan_accepted") >= 2);
        assertEquals(new Cell(60, 64, 0), rig.pose().cell());
    }

    /**
     * On a building site the goal is in sight, and a way to it does not lead through the end of the known world: a bot of
     * the live tower went 255 blocks off for a floor 50 over it, and was left on a pillar out there (December 30).
     */
    @Test
    void oneOfACrewDoesNotLeaveTheSiteForAWayUpItCannotSee() {
        NavRig rig = NavRig.walking().floor(-10, 120, -1, 1, 64).floor(-6, 120, -1, 1, 84);
        rig.loadedMaxX = 70;
        GoToAction walk = rig.goTo(NavRig.standOn(-5, 84, 0), com.vulpine.mcb.core.body.WalkRules.OPEN.withOnFootFirst());
        double far = 0;
        for (int i = 0; i < 1500 && walk.status() == Action.Status.RUNNING; i++) {
            rig.tick();
            far = Math.max(far, rig.pose().x());
        }
        assertEquals(Action.Status.FAILED, walk.status(), walk.detail());
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertTrue(far < 35, "went to x " + far);
    }

    @Test
    void aHostileCloseByIsRetreatedFromThenTheWalkIsPlannedAgain() {
        NavRig rig = NavRig.walking().floor(-5, 45, -3, 3, 64);
        rig.entities.add(new Entity("c1", "minecraft:creeper", 3.0, 64, 0.5, .6, 1.95, null, false, false));
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        assertEquals(1, rig.motor.routes.size());
        RouteOrder retreat = rig.motor.routes.get(0);
        assertEquals(2, retreat.points().size());
        assertTrue(retreat.points().get(1).x() < retreat.points().get(0).x(), "away from the creeper");
        assertEquals(0, rig.count("plan_accepted"), "the retreat comes before any planning");
        rig.entities.clear();
        rig.run(walk, 600);
        assertEquals(Action.Status.DONE, walk.status());
        assertEquals(1, rig.count("plan_accepted"));
        assertTrue(rig.count("native_route_finished") >= 2);
    }

    @Test
    void aHostileFarAwayDoesNotInterrupt() {
        NavRig rig = wide();
        rig.entities.add(new Entity("z1", "minecraft:zombie", 12.0, 64, 4.5, .6, 1.95, null, false, false));
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0));
        rig.tick();
        assertEquals(1, rig.count("plan_accepted"));
        assertEquals(1, rig.motor.routes.size());
        assertEquals(7, rig.motor.routes.get(0).points().size(), "the planned walk, not a retreat");
        rig.run(walk, 400);
        assertEquals(Action.Status.DONE, walk.status());
    }

    @Test
    void aRefusedRetreatIsAFaultNotSomethingToWalkPast() {
        NavRig rig = NavRig.scripted().floor(-5, 20, -3, 3, 64);
        rig.entities.add(new Entity("c1", "minecraft:creeper", 3.0, 64, 0.5, .6, 1.95, null, false, false));
        rig.scripted.refusal = "route_point";
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0));
        rig.tick();
        assertEquals(GoToAction.REFUSED, walk.reason());
    }

    private List<NavRig.Event> scenario() {
        NavRig rig = wide();
        rig.deadline = 0;
        rig.entities.add(new Entity("c1", "minecraft:cow", 8.5, 64, 0.5, .9, 1.4, null, false, false));
        rig.claims.claim(ClaimKey.stand(new Cell(12, 64, 1)), "other", 0);
        rig.walking.failNextRouteAt(5, "route_no_progress");
        GoToAction walk = rig.goTo(NavRig.standOn(30, 64, 2));
        rig.run(walk, 1500);
        assertEquals(Action.Status.DONE, walk.status());
        return rig.events;
    }

    @Test
    void theSameWorldTwiceGivesTheSameEventsInTheSameOrder() {
        List<NavRig.Event> first = scenario(), second = scenario();
        assertTrue(first.size() > 5);
        assertEquals(first, second);
    }

    /** Near enough and the walk stops to back away from a creeper: the way round it is the shorter one. */
    @Test
    void aCreeperOnTheLineIsWalkedRoundAndAZombieIsNot() {
        for (String type : new String[] {"minecraft:creeper", "minecraft:zombie"}) {
            NavRig rig = NavRig.walking().floor(0, 24, -8, 8, 64);
            rig.entities.add(new Entity("m", type, 8.5, 64, 0.5, .6, 1.8, null, false, false));
            GoToAction walk = rig.goTo(NavRig.standOn(24, 64, 0));
            rig.tick();
            RouteOrder first = rig.motor.routes.get(0);
            double nearest = first.points().stream().mapToDouble(p -> Math.hypot(p.x() - 8, p.z())).min().orElseThrow();
            if (type.endsWith("creeper")) assertTrue(nearest >= 4, "keeps out of its reach: " + nearest);
            else assertEquals(0, nearest, "a zombie is fought where it is met");
            assertEquals(Action.Status.RUNNING, walk.status());
        }
    }

    /** In a corridor there is no way round: the creeper's ground is dear, not closed. */
    @Test
    void aCreeperInACorridorIsStillWalkedUpTo() {
        NavRig rig = NavRig.walking().floor(0, 24, 0, 0, 64);
        rig.entities.add(new Entity("m", "minecraft:creeper", 12.5, 64, 0.5, .6, 1.8, null, false, false));
        rig.goTo(NavRig.standOn(24, 64, 0));
        rig.tick();
        assertEquals(1, rig.motor.routes.size());
    }

    /** A corridor past a creeper shut in behind its wall: live, a walk backed away from one and came on again for a minute. */
    @Test
    void aCreeperBehindAWallIsWalkedPast() {
        for (boolean shut : new boolean[] {true, false}) {
            NavRig rig = NavRig.reaching().floor(0, 24, -1, 3, 64);
            rig.world.fill(new Box(new Cell(0, 64, -1), new Cell(24, 66, -1)), "minecraft:bedrock");
            rig.world.fill(new Box(new Cell(0, 64, 1), new Cell(24, 66, 1)), "minecraft:bedrock");
            if (!shut) rig.world.fill(new Box(new Cell(7, 64, 1), new Cell(9, 66, 1)), "minecraft:air");
            rig.entities.add(new Entity("m", "minecraft:creeper", 8.5, 64, 2.5, .6, 1.7, null, false, false));
            GoToAction walk = rig.goTo(NavRig.standOn(24, 64, 0));
            for (int i = 0; i < 300 && walk.status() == Action.Status.RUNNING; i++) rig.tick();
            if (shut) assertEquals(Action.Status.DONE, walk.status(), walk.detail());
            assertEquals(shut, rig.count("reflex_retreat") == 0);
        }
    }
}
