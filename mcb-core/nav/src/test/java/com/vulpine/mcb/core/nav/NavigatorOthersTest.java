package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A walk that fails is blamed on another job only when the same search works once their cells are allowed. */
class NavigatorOthersTest {
    private static final Cell WALL_LOW = new Cell(5, 64, 0), WALL_HIGH = new Cell(5, 65, 0), POCKET = new Cell(5, 64, 0);
    private static final String STONE = "minecraft:stone";

    private static NavRig walled() {
        NavRig rig = NavRig.walking();
        rig.floor(0, 10, 0, 0, 64);
        rig.block(5, 64, 0, STONE).block(5, 65, 0, STONE);
        return rig;
    }

    @Test
    void aWayThatOnlyCrossesAnotherJobsCellsIsFailedAsTheirs() {
        NavRig rig = walled();
        Set<Cell> theirs = new HashSet<>(Set.of(WALL_LOW, WALL_HIGH));
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0), WalkRules.OPEN.withOthers(theirs::contains));
        rig.run(walk, 900);
        assertEquals(Action.OTHERS_CELLS, walk.reason(), walk.detail());
        assertFalse(Action.hindered(walk.reason()), "waiting on them is not the same as being hindered");
        assertFalse(walk.othersCells().isEmpty());
        assertTrue(theirs.containsAll(walk.othersCells()), "only their cells are named: " + walk.othersCells());
        assertEquals(walk.othersCells(), walk.outcome().othersCells());
        assertTrue(walk.detail().contains("others=" + walk.othersCells().size()), walk.detail());
    }

    @Test
    void aWayThatIsNotUnreachableForTheirSakeStaysPlainUnreachable() {
        NavRig rig = NavRig.walking();
        rig.floor(0, 3, 0, 0, 64);
        rig.floor(12, 14, 0, 0, 64);
        Set<Cell> theirs = new HashSet<>(Set.of(WALL_LOW, WALL_HIGH));
        GoToAction walk = rig.goTo(NavRig.standOn(13, 64, 0), WalkRules.OPEN.withOthers(theirs::contains));
        rig.run(walk, 900);
        assertEquals(GoToAction.UNREACHABLE, walk.reason(), walk.detail());
        assertTrue(walk.othersCells().isEmpty());
    }

    @Test
    void aWalkWithNobodyElsesCellsPlansOnceAndIsPlainUnreachable() {
        NavRig rig = NavRig.walking();
        rig.floor(0, 3, 0, 0, 64);
        rig.floor(12, 14, 0, 0, 64);
        GoToAction walk = rig.goTo(NavRig.standOn(13, 64, 0));
        rig.run(walk, 900);
        assertEquals(GoToAction.UNREACHABLE, walk.reason());
        assertEquals(1, rig.count("plan_accepted"), "no second search when nobody's cells could be the cause");
    }

    @Test
    void theSecondSearchRunsOnlyOnFailure() {
        NavRig rig = walled();
        Set<Cell> theirs = new HashSet<>(Set.of(new Cell(20, 64, 0)));
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0), WalkRules.OPEN.withOthers(theirs::contains));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertTrue(walk.othersCells().isEmpty());
    }

    /**
     * A chest sealed in bedrock but for one face, and that face is another job's wall: the only stand that reaches it is
     * dug out of their cells. No stand under the walk's own rules is not "no spot" when allowing their cells gives one.
     */
    private static NavRig pocket() {
        NavRig rig = NavRig.reaching();
        rig.body.inventory(new Inventory(Map.of("minecraft:iron_pickaxe", 1), 30));
        rig.floor(-4, 10, -4, 4, 64);
        rig.block(POCKET.x(), POCKET.y(), POCKET.z(), "minecraft:chest[facing=west]");
        for (int[] d : new int[][] {{0, -1, 0}, {0, 0, -1}, {0, 1, -1}, {0, 0, 1}, {0, 1, 1}, {1, 0, 0}, {1, 1, 0}, {0, 2, 0}}) {
            rig.block(POCKET.x() + d[0], POCKET.y() + d[1], POCKET.z() + d[2], "minecraft:bedrock");
        }
        rig.block(POCKET.x() - 1, 64, 0, STONE).block(POCKET.x() - 1, 65, 0, STONE);
        return rig;
    }

    @Test
    void aChestWhoseOnlyStandIsDugOutOfAnotherJobsCellsIsFailedAsTheirs() {
        NavRig rig = pocket();
        Set<Cell> theirs = Set.of(new Cell(4, 64, 0), new Cell(4, 65, 0));
        GoToAction walk = rig.goTo(Goal.reachToUse(POCKET), WalkRules.OPEN.withOthers(theirs::contains));
        rig.run(walk, 900);
        assertEquals(Action.OTHERS_CELLS, walk.reason(), walk.detail());
        assertFalse(walk.othersCells().isEmpty());
        assertTrue(theirs.containsAll(walk.othersCells()), "only their cells are named: " + walk.othersCells());
        assertEquals("stone", rig.world.state(new Cell(4, 64, 0)).replace("minecraft:", ""), "their wall is not cut");
        assertEquals(0, rig.count("plan_accepted"), "no plan under the walk's own rules: it had no stand");
    }

    @Test
    void theSameChestWithNobodyElsesWallIsReachedByCuttingIt() {
        NavRig rig = pocket();
        GoToAction walk = rig.goTo(Goal.reachToUse(POCKET), WalkRules.OPEN.withOthers(c -> false));
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    @Test
    void aChestWithNoStandEvenThroughTheirCellsIsStillNoSpot() {
        NavRig rig = pocket();
        rig.block(4, 64, 0, "minecraft:bedrock").block(4, 65, 0, "minecraft:bedrock");
        Set<Cell> theirs = Set.of(new Cell(0, 64, 3));
        GoToAction walk = rig.goTo(Goal.reachToUse(POCKET), WalkRules.OPEN.withOthers(theirs::contains));
        rig.run(walk, 900);
        assertEquals(GoToAction.NO_SPOT, walk.reason(), walk.detail());
        assertTrue(walk.othersCells().isEmpty());
        assertEquals(0, rig.count("plan_probe"), "no stand even with their cells allowed: nothing to search");
    }

    @Test
    void whenTheirCellsAreLetGoTheSameWalkGoesThrough() {
        NavRig rig = walled();
        Set<Cell> theirs = new HashSet<>(Set.of(WALL_LOW, WALL_HIGH));
        WalkRules rules = WalkRules.OPEN.withOthers(theirs::contains);
        GoToAction walk = rig.goTo(NavRig.standOn(8, 64, 0), rules);
        rig.run(walk, 900);
        assertEquals(Action.OTHERS_CELLS, walk.reason());
        theirs.clear();
        walk = rig.goTo(NavRig.standOn(8, 64, 0), rules);
        rig.run(walk, 900);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
    }

    @Test
    void aDeadEndThatNeverTouchedAnotherJobsCellsSkipsPlanProbe() {
        NavRig rig = NavRig.walking();
        rig.floor(0, 3, 0, 0, 64);
        rig.floor(12, 14, 0, 0, 64);
        Set<Cell> theirs = Set.of(new Cell(50, 64, 0));
        GoToAction walk = rig.goTo(NavRig.standOn(13, 64, 0), WalkRules.OPEN.withOthers(theirs::contains));
        rig.run(walk, 900);
        assertEquals(GoToAction.UNREACHABLE, walk.reason(), walk.detail());
        assertTrue(walk.othersCells().isEmpty());
        assertEquals(0, rig.count("plan_probe"), "dead end that never touched another job's cells must not run a duplicate probe search");
    }
}
