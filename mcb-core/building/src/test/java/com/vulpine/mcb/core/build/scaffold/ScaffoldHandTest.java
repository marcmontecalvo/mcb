package com.vulpine.mcb.core.build.scaffold;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** Branches the goldens do not pin: defaults, unloaded cells, the game rules on small shapes. */
class ScaffoldHandTest {
    private static final String STONE = "minecraft:stone";

    private static Cell c(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    private static MemoryWorld flat() {
        MemoryWorld w = new MemoryWorld();
        for (int x = -4; x < 14; x++) for (int z = -4; z < 14; z++) w.set(c(x, -1, z), STONE);
        return w;
    }

    @Test
    void aBridgeOffATowerTopUsesTheLongestRunByDefault() {
        MemoryWorld w = flat();
        for (int y = 0; y <= 5; y++) w.set(c(0, y, 0), ScaffoldGame.BLOCK);
        assertEquals(List.of(c(1, 5, 0)), Towers.bridgeCells(c(1, 5, 0), w, Facts.vanilla(), Set.of()));
        // The tower's distance is 0, so a run of six hangs from it and a seventh block would fall.
        assertEquals(6, Towers.bridgeCells(c(6, 5, 0), w, Facts.vanilla(), Set.of()).size());
        assertEquals(List.of(), Towers.bridgeCells(c(7, 5, 0), w, Facts.vanilla(), Set.of()));
    }

    /** From the rim of a platform over nothing no tower stands anywhere: the first block goes on the rim, the others out from it. */
    @Test
    void scaffoldingOutOverAnEdgeStandsOnTheFloor() {
        MemoryWorld w = flat();
        for (int x = 0; x <= 2; x++) w.set(c(x, 30, 0), STONE);
        assertEquals(List.of(c(2, 31, 0), c(3, 31, 0), c(4, 31, 0)), Towers.outrigger(c(4, 31, 0), w, Facts.vanilla(), Set.of()));
        assertEquals(7, Towers.outrigger(c(8, 31, 0), w, Facts.vanilla(), Set.of()).size(), "six hang");
        assertEquals(List.of(), Towers.outrigger(c(9, 31, 0), w, Facts.vanilla(), Set.of()), "a seventh falls");
        assertEquals(List.of(), Towers.outrigger(c(2, 31, 0), w, Facts.vanilla(), Set.of()), "that is a tower");
        assertEquals(List.of(), Towers.outrigger(c(4, 31, 0), w, Facts.vanilla(), Set.of(c(3, 31, 0), c(4, 31, 1), c(4, 31, -1), c(5, 31, 0))));
    }

    @Test
    void aBridgeNeedsAnOpenFloorCell() {
        MemoryWorld w = flat();
        w.set(c(1, 5, 0), STONE);
        assertEquals(List.of(), Towers.bridgeCells(c(1, 5, 0), w, Facts.vanilla(), Set.of()));
    }

    @Test
    void aColumnOverUnloadedGroundHasNoScaffoldCell() {
        MemoryWorld w = flat();
        w.unload(c(2, 3, 2));
        assertNull(Columns.columnScaffold(2, 2, 5, w, Facts.vanilla(), Set.of(), true));
        assertNull(Columns.scaffoldPos(c(2, 6, 2), w, Facts.vanilla(), Set.of(), false, false, true));
        // level: skips the pos's own column and takes the first neighbour (north) built up to pos's height
        assertEquals(c(2, 0, 1), Columns.scaffoldPos(c(2, 6, 2), w, Facts.vanilla(), Set.of(), true, true, true));
    }

    @Test
    void aColumnWhoseGroundIsTooDeepGivesNothing() {
        MemoryWorld w = new MemoryWorld(); // all air: the 64-cell search never finds ground
        assertNull(Columns.columnScaffold(0, 0, 10, w, Facts.vanilla(), Set.of(), false));
    }

    @Test
    void scaffoldingHangsSixSidewaysAndNoMore() {
        Predicate<Cell> ground = p -> p.equals(c(0, 0, 0));
        List<Cell> run = List.of(c(0, 0, 0), c(1, 0, 0), c(2, 0, 0), c(3, 0, 0), c(4, 0, 0), c(5, 0, 0), c(6, 0, 0));
        assertEquals(6, ScaffoldGame.distances(run, ground).get(c(6, 0, 0)));
        assertTrue(ScaffoldGame.canPlace(c(6, 0, 0), run.subList(0, 6), ground));
        assertFalse(ScaffoldGame.canPlace(c(7, 0, 0), run, ground));
        assertEquals(Set.of(), ScaffoldGame.survivors(run, ground, List.of(c(0, 0, 0))));
        assertEquals(List.of(c(0, 0, 0)), ScaffoldGame.roots(run, ground));
    }

    /** The short way to a block's distance gives what the game's rule gives for all the scaffolding that hangs together. */
    @Test
    void theDistanceOfOneBlockIsThatOfTheWholeStructure() {
        java.util.Random dice = new java.util.Random(7);
        for (int round = 0; round < 200; round++) {
            MemoryWorld w = new MemoryWorld();
            java.util.Set<Cell> all = new java.util.TreeSet<>();
            Cell at = c(0, 6, 0);
            for (int n = 0; n < 60; n++) {
                all.add(at);
                w.set(at, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
                Cell next = at.offset(dice.nextInt(3) - 1, 0, 0);
                if (dice.nextInt(2) == 0) next = at.offset(0, 0, dice.nextInt(3) - 1);
                if (dice.nextInt(3) == 0) next = at.offset(0, dice.nextInt(3) - 1, 0);
                at = next;
            }
            for (Cell p : all) if (dice.nextInt(12) == 0 && !all.contains(p.offset(0, -1, 0))) w.set(p.offset(0, -1, 0), "minecraft:stone");
            var game = ScaffoldGame.distances(all, p -> !all.contains(p.offset(0, -1, 0)) && "minecraft:stone".equals(w.state(p.offset(0, -1, 0))));
            for (Cell p : all) assertEquals(game.get(p), Towers.scaffoldDistance(p, w, Facts.vanilla()), round + " " + p.text());
        }
    }
}
