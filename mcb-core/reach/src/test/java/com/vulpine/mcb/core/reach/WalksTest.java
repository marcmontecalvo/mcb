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

    /** Live, 2026-12-29: a tower plan asked of 249 columns in turn, each a search to the limit, and held the server 5 s. */
    @Test
    void aHundredColumnsInOpenCountryCostLittleMoreThanOne() {
        assertTrue(reads(90, 100, true) < 5 * reads(90, 1, true)); // one alone takes some 60,000 since a search goes toward the body
    }

    @Test
    void aHundredColumnsWithNoWayUpCostLittleMoreThanOne() {
        assertTrue(reads(60, 100, false) < 3 * reads(60, 1, false));
    }

    /** What it takes to ask of {@code n} columns far off, on the ground or on a wide platform no walk leads to. */
    private static long reads(int field, int n, boolean ground) {
        MemoryWorld w = new MemoryWorld().fill(new Box(new Cell(-field, 63, -field), new Cell(field, 63, field)), STONE)
            .fill(new Box(new Cell(20, 75, 20), new Cell(59, 75, 59)), STONE);
        Effort effort = new Effort();
        Walks walks = new Walks(ReachFixtures.world(w, effort), new Cell(0, 64, 0), 3);
        int low = ground ? 64 : 76, off = ground ? 65 : 25;
        for (int i = 0; i < n; i++) {
            int x = off + i % 10 * 2, z = off + i / 10 * 2;
            assertEquals(ground, walks.reaches(new Cell(x, low + 4, z), column(x, z, low, low + 3)));
        }
        return effort.reads();
    }

    /** Live, 2026-12-29: from a cave under the lawn every column up on the lawn passed for one it could climb. */
    @Test
    void openCountryIsOutOfReachForABodyThatHasSeenAllOfItsCave() {
        MemoryWorld w = new MemoryWorld().fill(new Box(new Cell(-90, 60, -90), new Cell(90, 69, 90)), STONE)
            .fill(new Box(new Cell(-3, 64, -3), new Cell(3, 66, 3)), "minecraft:air");
        Walks walks = new Walks(ReachFixtures.world(w), new Cell(0, 64, 0), 3);
        assertTrue(walks.reaches(new Cell(2, 65, 2), column(2, 2, 64, 64)), "in the cave");
        assertFalse(walks.reaches(new Cell(5, 70, 5), Map.of()));
        assertFalse(walks.reaches(new Cell(5, 74, 5), column(5, 5, 70, 73)));
        w.fill(new Box(new Cell(1, 67, 1), new Cell(1, 70, 1)), "minecraft:air");
        walks = new Walks(ReachFixtures.world(w), new Cell(0, 64, 0), 3);
        assertFalse(walks.reaches(new Cell(5, 70, 5), Map.of()));
        assertTrue(walks.reaches(new Cell(5, 70, 5), column(1, 1, 64, 69)), "up a shaft in its roof");
    }

    @Test
    void whatWasFoundOfOneColumnDoesNotHideTheWayAnotherOpens() {
        Walks walks = walks(20);
        assertFalse(walks.reaches(ON_TOP, Map.of()));
        assertFalse(walks.reaches(new Cell(6, 73, 6), column(6, 6, 71, 72)));
        assertTrue(walks.reaches(ON_TOP, column(4, 6, 64, 70)));
        assertFalse(walks.reaches(ON_TOP, column(3, 6, 64, 70)), "a step short of the platform");
    }

    @Test
    void theCellsAWalkToAStandComesFromAreItsPlatform() {
        assertEquals(16, walks(20).before(List.of(ON_TOP)).size());
        assertEquals(Set.of(), walks(90).before(List.of(new Cell(3, 64, 3))), "the open field has no end");
    }
}
