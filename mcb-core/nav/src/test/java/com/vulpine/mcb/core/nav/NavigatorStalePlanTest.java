package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Blocks that change while a search is under way. House-large run 20261218T232742729399Z: a partial route (the search
 * ran out of its 10000 nodes, 4 s with the body standing still) was thrown away because a block changed next to its
 * last node, and the same search ran again. A partial route is asked what the change did to it, edge by edge as a route
 * being walked is: a change that breaks nothing leaves it alone, one that breaks an edge cuts the route there and the
 * way up to it is walked while the rest is planned again from its end, as a player walks to the wall he sees is in the
 * way before he goes round it. A route that reached its goal is cheap to search again and is, on any change near it.
 */
class NavigatorStalePlanTest {
    /** A wall across a wide floor with its only gap far off: the search runs out of nodes long before it finds the way. */
    private static NavRig walled() {
        NavRig rig = NavRig.walking().floor(0, 120, -130, 130, 64);
        rig.world.fill(new Box(new Cell(60, 64, -130), new Cell(60, 66, 129)), "minecraft:bedrock");
        rig.deadline = 0; // 63 expansions a tick: the search spans many ticks
        return rig;
    }

    private static GoToAction walk(NavRig rig) {
        return rig.goTo(NavRig.standOn(110, 64, 0));
    }

    /** The partial route a quiet world gives: what the search finds with nothing changing under it. */
    private static List<Spot> quietRoute() {
        NavRig rig = walled();
        walk(rig);
        while (rig.motor.routes.isEmpty() && rig.now < 600) rig.tick();
        assertEquals("incomplete", rig.named("plan_finished").get(0).fields().get("status"));
        return rig.motor.routes.get(0).points();
    }

    private static void searchOneTick(NavRig rig) {
        rig.tick();
        assertEquals(0, rig.count("plan_finished"), "still searching");
    }

    /** Past the flood and the estimate's fields (sliced by the deadline too, and first): the search itself has run a while. */
    private static void searchBegun(NavRig rig) {
        while (rig.nav.expanded() < 500 && rig.now < 600) rig.tick();
        assertEquals(0, rig.count("plan_finished"), "still searching");
    }

    private static void searchOn(NavRig rig) {
        while (rig.count("plan_finished") == 0 && rig.now < 600) rig.tick();
        assertEquals("incomplete", rig.named("plan_finished").get(0).fields().get("status"));
    }

    @Test
    void aBlockBesideAPartialRouteThatLeavesItWalkableKeepsIt() {
        List<Spot> quiet = quietRoute();
        Spot mid = quiet.get(quiet.size() / 2);
        int[] beside = null;
        for (int dz : new int[] {1, -1}) {
            int z = (int) Math.floor(mid.z()) + dz;
            if (quiet.stream().noneMatch(p -> (int) Math.floor(p.x()) == (int) Math.floor(mid.x()) && (int) Math.floor(p.z()) == z)) {
                beside = new int[] {(int) Math.floor(mid.x()), z};
                break;
            }
        }
        assertTrue(beside != null, "a cell next to the route that is not on it");
        NavRig rig = walled();
        GoToAction walk = walk(rig);
        searchBegun(rig);
        rig.block(beside[0], 64, beside[1], "minecraft:stone");
        while (rig.motor.routes.isEmpty() && rig.now < 600) rig.tick();
        assertEquals(0, rig.count("plan_stale"), () -> rig.named("plan_stale").toString());
        assertEquals(1, rig.count("plan_accepted"), "the partial route was walked, not searched for again");
        assertEquals(Action.Status.RUNNING, walk.status());
    }

    @Test
    void aBlockInThePathOfAPartialRouteCutsItThereAndTheWayUpToItIsWalkedAtOnce() {
        List<Spot> quiet = quietRoute();
        Spot mid = quiet.get(quiet.size() / 2);
        int x = (int) Math.floor(mid.x()), z = (int) Math.floor(mid.z());
        NavRig rig = walled();
        GoToAction walk = walk(rig);
        searchBegun(rig);
        rig.block(x, 64, z, "minecraft:stone");
        rig.block(x, 65, z, "minecraft:stone");
        while (rig.motor.routes.isEmpty() && rig.now < 600) rig.tick();
        assertEquals(1, rig.count("plan_stale"));
        assertEquals(1, rig.count("plan_accepted"), "no search began again before the body moved");
        List<Spot> walked = rig.motor.routes.get(0).points();
        assertTrue(walked.size() >= 2 && walked.size() < quiet.size(), "the way up to the block: " + walked.size());
        assertTrue(walked.stream().noneMatch(p -> (int) Math.floor(p.x()) == x && (int) Math.floor(p.z()) == z),
            "none of it through the block");
        assertEquals(Action.Status.RUNNING, walk.status());
    }

    @Test
    void aBlockBesideARouteThatReachedItsGoalPlansAgainAsEver() {
        NavRig rig = NavRig.walking().floor(0, 200, -3, 3, 64);
        rig.deadline = 0;
        GoToAction walk = rig.goTo(NavRig.standOn(190, 64, 0));
        searchOneTick(rig);
        rig.block(100, 64, 1, "minecraft:stone");
        while (rig.count("plan_finished") == 0 && rig.now < 100) rig.tick();
        assertEquals("reached", rig.named("plan_finished").get(0).fields().get("status"));
        assertEquals(1, rig.count("plan_stale"), "a finished route is cheap to search again: nothing near it is trusted");
        assertTrue(rig.motor.routes.isEmpty());
        assertEquals(2, rig.count("plan_accepted"));
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertFalse(rig.motor.routes.isEmpty());
    }

    /**
     * A route to the goal that took thousands of steps to find is asked what the change did, too. Two bots on a beam: the one
     * built its way over the other, whose long search was thrown away each time, until its walk was given up (December 30).
     */
    @Test
    void aBlockBesideARouteThatWasLongInTheFindingKeepsIt() {
        NavRig rig = NavRig.walking().floor(0, 80, -30, 30, 64);
        rig.world.fill(new Box(new Cell(50, 64, -30), new Cell(50, 66, 28)), "minecraft:bedrock");
        rig.deadline = 0;
        GoToAction walk = rig.goTo(NavRig.standOn(75, 64, 0));
        searchBegun(rig);
        rig.block(51, 64, 27, "minecraft:stone"); // beside the way back from the gap at z 29
        while (rig.count("plan_finished") == 0 && rig.now < 600) rig.tick();
        var found = rig.named("plan_finished").get(0).fields();
        assertEquals("reached", found.get("status"));
        assertTrue((int) found.get("expanded") > 2_000, "long: " + found);
        assertEquals(1, rig.count("plan_accepted"), () -> rig.named("plan_stale").toString());
        assertFalse(rig.motor.routes.isEmpty());
        rig.run(walk, 3000);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    /** What stood round the body when a long search began has changed: it begins again now, not when it is through. */
    @Test
    void aBlockPutDownRightBesideTheStartBeginsALongSearchAgainAtOnce() {
        NavRig rig = walled();
        walk(rig);
        searchBegun(rig);
        rig.block(1, 64, 0, "minecraft:stone");
        rig.block(1, 65, 0, "minecraft:stone");
        for (int i = 0; i < 20; i++) rig.tick(); // by then it is known to be a long one
        assertEquals(2, rig.count("plan_accepted"), "begun again");
        assertEquals(0, rig.count("plan_finished"), "the first was not brought to its end");
        searchOn(rig);
        assertFalse(rig.motor.routes.isEmpty());
    }

    /** A teammate digs its way beside the route: blocks change there in every search, and the body would stand for good. */
    @Test
    void aRouteBesideATeammateThatKeepsDiggingIsWalkedAllTheSame() {
        NavRig rig = NavRig.walking().floor(0, 60, -20, 20, 64);
        rig.world.fill(new Box(new Cell(30, 64, -20), new Cell(30, 66, 18)), "minecraft:bedrock");
        rig.deadline = 0;
        GoToAction walk = rig.goTo(NavRig.standOn(50, 64, 0));
        while (walk.status() == Action.Status.RUNNING && rig.now < 2000) {
            rig.block(30, 67, 19, rig.now % 2 == 0 ? "minecraft:stone" : "minecraft:air");
            rig.block(31, 64, 17, rig.now % 2 == 0 ? "minecraft:stone" : "minecraft:air");
            rig.tick();
        }
        assertTrue(rig.count("plan_stale") >= 1, "the searches were disturbed");
        assertEquals(Action.Status.DONE, walk.status(), () -> walk.detail() + rig.named("plan_stale"));
    }
}
