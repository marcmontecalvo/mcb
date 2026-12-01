package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.WorldScan.Found;
import com.vulpine.mcb.core.world.WorldScan.Query;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Finding blocks by kind in the loaded world. */
class WorldScanTest {
    private static final String LOG = "minecraft:oak_log", ORE = "minecraft:iron_ore";
    private static final Cell O = new Cell(0, 64, 0);
    private final MemoryWorld world = new MemoryWorld();
    private final WorldScan scan = WorldScan.over(world);

    private static Query query(Set<String> blocks, int radius, int limit) {
        return new Query(blocks, O, radius, radius, radius, limit);
    }

    @Test
    void theNearestComeFirstWhateverTheirState() {
        world.set(new Cell(9, 64, 0), "oak_log[axis=x]").set(new Cell(-3, 64, 0), "oak_log[axis=y]").set(new Cell(0, 70, 0), "iron_ore");
        assertEquals(List.of(new Found(new Cell(-3, 64, 0), LOG), new Found(new Cell(0, 70, 0), ORE), new Found(new Cell(9, 64, 0), LOG)),
            scan.find(query(Set.of(LOG, ORE), 10, 10)));
        assertEquals(List.of(new Found(new Cell(0, 70, 0), ORE)), scan.find(query(Set.of(ORE), 10, 10)));
        assertEquals(List.of(), scan.find(query(Set.of(), 10, 10)));
    }

    @Test
    void theAreaIsASquareColumn() {
        world.set(new Cell(8, 64, 8), LOG).set(new Cell(9, 64, 0), LOG).set(new Cell(0, 67, 0), LOG).set(new Cell(0, 60, 0), LOG);
        List<Found> found = scan.find(new Query(Set.of(LOG), O, 8, 2, 4, 10));
        assertEquals(List.of(new Cell(0, 60, 0), new Cell(8, 64, 8)), found.stream().map(Found::cell).toList());
    }

    @Test
    void theLimitKeepsTheNearestAndTiesGoByCell() {
        for (int x = 1; x <= 5; x++) world.set(new Cell(x, 64, 0), LOG).set(new Cell(-x, 64, 0), LOG);
        List<Found> found = scan.find(query(Set.of(LOG), 10, 3));
        assertEquals(List.of(new Cell(-1, 64, 0), new Cell(1, 64, 0), new Cell(-2, 64, 0)), found.stream().map(Found::cell).toList());
    }

    @Test
    void cellsThatAreNotLoadedAreNotFound() {
        world.set(new Cell(2, 64, 0), LOG).unload(new Cell(2, 64, 0));
        assertEquals(List.of(), scan.find(query(Set.of(LOG), 10, 3)));
    }

    @Test
    void aSearchIsTheSameAsReadingEveryCell() {
        Random rng = new Random(7);
        for (int i = 0; i < 400; i++) {
            world.set(new Cell(rng.nextInt(80) - 40, 40 + rng.nextInt(50), rng.nextInt(80) - 40), rng.nextBoolean() ? LOG : ORE);
        }
        Query q = new Query(Set.of(LOG), new Cell(-5, 61, 7), 30, 20, 15, 25);
        List<Cell> expected = new ArrayList<>();
        for (Cell c : q.area()) if (LOG.equals(BlockState.name(world.state(c)))) expected.add(c);
        expected.sort(Comparator.comparingLong((Cell c) -> c.distanceSquared(q.centre())).thenComparing(c -> c));
        assertEquals(expected.subList(0, 25), scan.find(q).stream().map(Found::cell).toList());
    }

    /** Counts what the search touches. */
    private final class Counted implements SectionScan.Sections {
        final List<Cell> asked = new ArrayList<>();
        int read;
        private final Set<Cell> holding;

        Counted(Set<Cell> holding) {
            this.holding = holding;
        }

        @Override
        public SectionScan.Reader open(Cell section, Set<String> blocks) {
            asked.add(section);
            if (!holding.contains(section)) return null;
            return (x, y, z) -> {
                read++;
                String block = BlockState.name(world.state(new Cell(x, y, z)));
                return blocks.contains(block) ? block : null;
            };
        }
    }

    @Test
    void sectionsWithoutTheBlockAreSkippedUnread() {
        world.set(new Cell(20, 64, 4), LOG);
        Counted sections = new Counted(Set.of(new Cell(1, 4, 0)));
        assertEquals(1, new SectionScan(sections).find(new Query(Set.of(LOG), new Cell(8, 72, 8), 40, 24, 24, 5)).size());
        assertEquals(16 * 16 * 16, sections.read);
        assertTrue(sections.asked.size() > 30);
    }

    @Test
    void theSearchStopsOnceNothingNearerIsLeft() {
        world.set(new Cell(8, 72, 9), LOG);
        Counted sections = new Counted(Set.of(new Cell(0, 4, 0), new Cell(2, 4, 0)));
        assertEquals(1, new SectionScan(sections).find(new Query(Set.of(LOG), new Cell(8, 72, 8), 64, 48, 48, 1)).size());
        assertEquals(List.of(new Cell(0, 4, 0)), sections.asked);
    }

    @Test
    void aBadQueryIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new Query(Set.of(LOG), O, -1, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Query(Set.of(LOG), O, 1, -1, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new Query(Set.of(LOG), O, 1, 1, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new Query(Set.of(LOG), O, 1, 1, 1, 0));
    }
}
