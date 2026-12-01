package com.vulpine.mcb.core.reach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WalksTest {
    private static final String STONE = "minecraft:stone";
    private static final String SCAFFOLD = "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]";
    private static final Cell ON_TOP = new Cell(6, 71, 6);

    /** A field and a platform six above it that no walk leads to. */
    private static Walks walks(int field) {
        MemoryWorld w = new MemoryWorld().fill(new Box(new Cell(-field, 63, -field), new Cell(field, 63, field)), STONE)
            .fill(new Box(new Cell(5, 70, 5), new Cell(8, 70, 8)), STONE);
        return new Walks(ReachFixtures.world(w), new Cell(0, 64, 0), 3);
    }

    private static Map<Cell, String> column(int x, int z, int low, int high) {
        Map<Cell, String> out = new HashMap<>();
        for (int y = low; y <= high; y++) out.put(new Cell(x, y, z), SCAFFOLD);
        return out;
    }

    @Test
    void aColumnFromTheGroundAtTheEdgeIsAWayUp() {
        assertFalse(walks(20).reaches(ON_TOP, Map.of()));
        assertTrue(walks(20).reaches(ON_TOP, column(4, 6, 64, 70)));
        assertTrue(walks(20).reaches(new Cell(4, 71, 6), column(4, 6, 64, 70)), "the top of the column itself");
    }

    @Test
    void aColumnOnThePlatformIsNone() {
        assertFalse(walks(20).reaches(new Cell(6, 73, 6), column(6, 6, 71, 72)));
    }

    @Test
    void whatIsFarAcrossOpenCountryIsNotOutOfReach() {
        assertTrue(walks(90).reaches(new Cell(80, 64, 80), Map.of()));
    }

    @Test
    void theCellsAWalkToAStandComesFromAreItsPlatform() {
        assertEquals(16, walks(20).before(List.of(ON_TOP)).size());
        assertEquals(Set.of(), walks(90).before(List.of(new Cell(3, 64, 3))), "the open field has no end");
    }
}
