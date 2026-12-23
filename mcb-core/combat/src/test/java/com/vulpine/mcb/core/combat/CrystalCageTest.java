package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The bars round an end crystal: which side is opened, from where, and where the shot through the gap is taken. */
class CrystalCageTest {
    private final Map<Cell, String> world = new HashMap<>();

    /** The bars the game puts round a guarded pillar's crystal, which stands one above their lowest row. */
    private void bars(int x, int y, int z) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int up = 0; up <= 3; up++) {
                    if (Math.abs(dx) == 2 || Math.abs(dz) == 2 || up == 3) {
                        world.put(new Cell(x + dx, y - 1 + up, z + dz), "minecraft:iron_bars[east=true,north=false]");
                    }
                }
            }
        }
    }

    private CrystalCage at(int x, int y, int z) {
        return CrystalCage.around(c -> world.getOrDefault(c, "minecraft:air"), x + 0.5, y, z + 0.5);
    }

    @Test
    void aCrystalInTheOpenHasNoCage() {
        assertNull(at(12, 80, -40));
    }

    @Test
    void aCageWithAWholeSideBrokenOpenIsNoCage() {
        bars(12, 80, -40);
        for (int y = 79; y <= 81; y++) world.remove(new Cell(12, y, -38));
        assertNull(at(12, 80, -40));
    }

    @Test
    void theSideTowardTheMiddleOfTheIslandIsOpened() {
        for (int[] c : new int[][] {{12, -40, 0, 1}, {-13, -40, 0, 1}, {-40, 12, 1, 0}, {42, 0, -1, 0}, {5, 40, 0, -1}}) {
            world.clear();
            bars(c[0], 80, c[1]);
            CrystalCage cage = at(c[0], 80, c[1]);
            assertNotNull(cage);
            assertEquals(new CrystalCage(new Cell(c[0], 80, c[1]), c[2], c[3]), cage);
            assertEquals(new Cell(c[0] + 3 * c[2], 79, c[1] + 3 * c[3]), cage.perch());
        }
    }

    @Test
    void theBarsAreBrokenLowestFirstAndThenTheSideIsOpen() {
        bars(12, 80, -40);
        CrystalCage cage = at(12, 80, -40);
        for (int y = 79; y <= 81; y++) {
            assertFalse(cage.open(world::get));
            assertEquals(new Cell(12, y, -38), cage.nextBars(world::get));
            world.put(new Cell(12, y, -38), "minecraft:air");
        }
        assertNull(cage.nextBars(world::get));
        assertTrue(cage.open(world::get));
    }

    @Test
    void theShotComesStraightThroughTheGapFromOutsideTheBlast() {
        bars(12, 80, -40);
        double[] stand = at(12, 80, -40).stand(62, List.of(new double[] {12.5, 80, -39.5}));
        assertEquals(12.5, stand[0], 1e-9, "no slant: the gap is one block wide");
        double back = stand[1] + 39.5;
        assertFalse(BossPlan.inBlast(back));
        assertTrue(Math.hypot(back, 80 - 62) <= BossPlan.DRAGON_BOW_RANGE - 2, "in bow range");
    }
}
