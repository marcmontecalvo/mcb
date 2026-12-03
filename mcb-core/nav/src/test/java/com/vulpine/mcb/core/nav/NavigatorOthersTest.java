package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A walk that fails is blamed on another job only when the same search works once their cells are allowed. */
class NavigatorOthersTest {
    private static final Cell WALL_LOW = new Cell(5, 64, 0), WALL_HIGH = new Cell(5, 65, 0);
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
}
