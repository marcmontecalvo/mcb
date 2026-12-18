package com.vulpine.mcb.core.build.scaffold;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The towers beyond the golden rows' radius: the columns just out of it, for a cell every nearer column is shut off from. */
class TowersTest {
    private static final String STONE = "minecraft:stone";
    private static final BlockFacts FACTS = Facts.vanilla();
    private static final Cell POS = new Cell(0, 3, 0);
    /** Scores a stance only with its feet level with the cell, as the reach check does four out. */
    private static final TowerReach LEVEL = (foot, cells) -> foot.y() == POS.y() ? 2 : 0;

    private static MemoryWorld flat() {
        MemoryWorld w = new MemoryWorld();
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) w.set(new Cell(x, -1, z), STONE);
        return w;
    }

    /** Every column within three of the cell is the template's (an overhang's footprint, a wall). */
    private static Set<Cell> nearShut() {
        Set<Cell> out = new HashSet<>();
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) if (dx * dx + dz * dz <= 9) out.add(new Cell(dx, 0, dz));
        return out;
    }

    @Test
    void noNearColumnLeavesTheNearestOneJustBeyond() {
        MemoryWorld w = flat();
        assertTrue(Towers.towerCells(POS, w, FACTS, nearShut(), true, true, LEVEL, false).isEmpty());
        // the nearest column out of the radius: (-3, -1), ten out squared
        assertEquals(List.of(new Cell(-3, 0, -1), new Cell(-3, 1, -1), new Cell(-3, 2, -1)),
            Towers.farTowerCells(POS, w, FACTS, nearShut(), true, LEVEL));
    }

    @Test
    void theFarRingSkipsTheNearColumns() {
        MemoryWorld w = flat();
        List<Cell> calls = new java.util.ArrayList<>();
        Towers.farTowerCells(POS, w, FACTS, Set.of(), true, (foot, cells) -> {
            calls.add(foot);
            return 0;
        });
        assertTrue(calls.stream().allMatch(f -> f.x() * f.x() + f.z() * f.z() > 9 && f.x() * f.x() + f.z() * f.z() <= 16), calls.toString());
        assertTrue(!calls.isEmpty());
    }

    @Test
    void nothingBeyondReachesIsEmpty() {
        assertTrue(Towers.farTowerCells(POS, flat(), FACTS, Set.of(), true, (foot, cells) -> 0).isEmpty());
    }

    @Test
    void reachesTargetWhenStandingTwoOrThreeBlocksAbove() {
        MemoryWorld w = flat();
        TowerReach two = (foot, cells) -> foot.y() == POS.y() + 2 ? 2 : 0;
        assertTrue(Towers.towerCells(POS, w, FACTS, Set.of(), true, true, two, false).isEmpty(),
            "towerCells must keep golden y+1 ceiling");
        List<Cell> twoAbove = Towers.highTowerCells(POS, w, FACTS, Set.of(), true, two);
        assertEquals(POS.y() + 1, twoAbove.getLast().y(), twoAbove.toString());

        TowerReach three = (foot, cells) -> foot.y() == POS.y() + 3 ? 2 : 0;
        assertTrue(Towers.towerCells(POS, w, FACTS, Set.of(), true, true, three, false).isEmpty(),
            "towerCells must keep golden y+1 ceiling");
        List<Cell> threeAbove = Towers.highTowerCells(POS, w, FACTS, Set.of(), true, three);
        assertEquals(POS.y() + 2, threeAbove.getLast().y(), threeAbove.toString());
    }
}
