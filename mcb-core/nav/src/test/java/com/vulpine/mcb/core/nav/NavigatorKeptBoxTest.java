package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * A closed box another job owns (a finished build's cells stay owned): a walk goes in through its door and edits none of
 * its cells, and a box without a door is walked around, never cut through.
 */
class NavigatorKeptBoxTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell DOOR_LOW = new Cell(4, 64, 0), DOOR_HIGH = new Cell(4, 65, 0);

    /** A 5 by 5 box, walls two high and a roof, on a wide floor; the door on its west wall when asked. */
    private static NavRig box(boolean door) {
        NavRig rig = NavRig.reaching();
        rig.floor(0, 14, -6, 6, 64);
        for (int x = 4; x <= 8; x++) {
            for (int z = -2; z <= 2; z++) {
                boolean wall = x == 4 || x == 8 || z == -2 || z == 2;
                rig.block(x, 66, z, STONE);
                if (wall) rig.block(x, 64, z, STONE).block(x, 65, z, STONE);
            }
        }
        if (door) {
            rig.block(4, 64, 0, "minecraft:oak_door[facing=west,half=lower,open=false]");
            rig.block(4, 65, 0, "minecraft:oak_door[facing=west,half=upper,open=false]");
        }
        return rig;
    }

    private static Set<Cell> cells() {
        Set<Cell> out = new TreeSet<>();
        for (int x = 4; x <= 8; x++) for (int y = 64; y <= 66; y++) for (int z = -2; z <= 2; z++) out.add(new Cell(x, y, z));
        return out;
    }

    private static Map<Cell, String> states(NavRig rig) {
        Map<Cell, String> out = new HashMap<>();
        for (Cell c : cells()) out.put(c, rig.world.state(c));
        return out;
    }

    /** The box cells that changed other than a door swinging open or shut. */
    private static Set<Cell> edited(Map<Cell, String> before, NavRig rig) {
        Set<Cell> out = new TreeSet<>();
        for (Cell c : cells()) {
            String was = before.get(c), now = rig.world.state(c);
            if (was.equals(now)) continue;
            if (was.contains("_door") && now.contains("_door")) continue;
            out.add(c);
        }
        return out;
    }

    private static WalkRules theirs() {
        Set<Cell> owned = cells();
        return WalkRules.OPEN.withOthers(owned::contains);
    }

    @Test
    void aWalkGoesInThroughTheDoorOfABoxAnotherJobOwns() {
        NavRig rig = box(true);
        Map<Cell, String> before = states(rig);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0), theirs());
        rig.run(walk, 1500);
        assertEquals(Action.Status.DONE, walk.status(), walk.detail());
        assertEquals(Set.of(), edited(before, rig), "no owned cell was broken or placed");
        assertTrue(rig.pose().x() > 4.5, "it is inside: " + rig.pose());
    }

    @Test
    void theDoorCellsAreOwnedButOpeningThemIsNotAnEditTheWalkIsRefusedFor() {
        NavRig rig = box(true);
        Set<Cell> owned = cells();
        assertTrue(owned.contains(DOOR_LOW) && owned.contains(DOOR_HIGH));
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0), WalkRules.OPEN.withOthers(owned::contains));
        rig.run(walk, 1500);
        assertEquals(Action.Status.DONE, walk.status(), "reason=" + walk.reason() + " " + walk.detail());
        assertTrue(walk.othersCells().isEmpty());
    }

    @Test
    void aBoxWithoutADoorIsNeverCutIntoAndTheWalkIsFailedAsTheirs() {
        NavRig rig = box(false);
        Map<Cell, String> before = states(rig);
        GoToAction walk = rig.goTo(NavRig.standOn(6, 64, 0), theirs());
        rig.run(walk, 1500);
        assertEquals(Action.OTHERS_CELLS, walk.reason(), walk.detail());
        assertEquals(Set.of(), edited(before, rig));
        assertTrue(cells().containsAll(walk.othersCells()), "only the box is named: " + walk.othersCells());
    }

    @Test
    void aBoxWithoutADoorIsWalkedAroundWhenTheGoalIsOutside() {
        NavRig rig = box(false);
        Map<Cell, String> before = states(rig);
        GoToAction walk = rig.goTo(NavRig.standOn(12, 64, 0), theirs());
        rig.run(walk, 2500);
        assertEquals(Action.Status.DONE, walk.status(), "reason=" + walk.reason() + " " + walk.detail());
        assertEquals(Set.of(), edited(before, rig));
    }
}
