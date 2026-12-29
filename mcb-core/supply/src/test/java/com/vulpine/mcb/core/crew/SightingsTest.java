package com.vulpine.mcb.core.crew;

import static org.junit.jupiter.api.Assertions.*;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldScan.Found;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Where a crew has seen what can be gathered: one record for each kind and each 16 blocks of the world. */
class SightingsTest {
    private static final String LOG = "minecraft:oak_log", IRON = "minecraft:iron_ore", DEEP = "minecraft:deepslate_iron_ore";
    private static final Cell HERE = new Cell(0, 64, 0);

    private final MemoryWorld world = new MemoryWorld();
    private final Sightings seen = new Sightings(() -> world);

    private void note(String block, long tick, Cell... cells) {
        for (Cell cell : cells) world.unload(cell);
        seen.note(java.util.Arrays.stream(cells).map(c -> new Found(c, block)).toList(), tick);
    }

    private Cell nearest(String... blocks) {
        return seen.nearest(Set.of(blocks), HERE, c -> true).map(Sightings.Sighting::cell).orElse(null);
    }

    @Test
    void theNearestOfTheKindsAskedForIsGiven() {
        note(LOG, 1, new Cell(100, 64, 0));
        note(IRON, 1, new Cell(60, 20, 0));
        note(DEEP, 1, new Cell(40, -20, 0));
        assertEquals(new Cell(100, 64, 0), nearest(LOG));
        assertEquals(new Cell(60, 20, 0), nearest(IRON, DEEP));
        assertNull(nearest("minecraft:sand"));
        assertTrue(seen.nearest(Set.of(LOG), HERE, c -> c.x() < 50).isEmpty(), "out of the bound");
    }

    @Test
    void whatLiesTogetherIsOneRecordWithItsCount() {
        note(LOG, 1, new Cell(100, 64, 0), new Cell(100, 65, 0), new Cell(100, 66, 0));
        note(LOG, 7, new Cell(100, 65, 0), new Cell(100, 66, 0));
        assertEquals(1, seen.all().size());
        var only = seen.all().getFirst();
        assertEquals(2, only.count(), "the last look says how much there is");
        assertEquals(7, only.seenTick());
    }

    @Test
    void whatIsGoneIsForgottenAndTheRestOfItIsStillKnown() {
        var first = new Cell(100, 64, 0);
        var second = new Cell(100, 65, 0);
        note(LOG, 1, first, second);
        assertEquals(first, nearest(LOG), "not loaded: believed");
        world.set(first, "minecraft:air");
        assertEquals(second, nearest(LOG));
        world.set(second, "minecraft:air");
        assertNull(nearest(LOG));
        assertTrue(seen.all().isEmpty());
    }

    @Test
    void onlySoManyOfAKindAreKeptTheOldestGoFirst() {
        for (int i = 0; i < Sightings.KEPT + 5; i++) note(LOG, i, new Cell(16 * i, 64, 0));
        note(IRON, 0, new Cell(5, 20, 0));
        assertEquals(Sightings.KEPT + 1, seen.all().size());
        assertEquals(new Cell(16 * 5, 64, 0), nearest(LOG));
        assertNotNull(nearest(IRON));
    }

    @Test
    void savedAndLoadedItIsTheSameButOld() {
        note(LOG, 9, new Cell(100, 64, 0), new Cell(100, 65, 0));
        note(IRON, 9, new Cell(-60, 20, -3));
        var again = new Sightings(() -> world);
        again.load(Sightings.read(seen.save()));
        assertEquals(seen.save(), again.save());
        assertEquals(0, again.all().getFirst().seenTick());
        assertThrows(IllegalArgumentException.class, () -> Sightings.read(List.of("nope")));
        assertThrows(IllegalArgumentException.class, () -> Sightings.read(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> Sightings.read(List.of(Map.of("block", LOG, "cells", List.of("x"), "count", 1))));
        assertThrows(IllegalArgumentException.class, () -> Sightings.read(List.of(Map.of("block", LOG, "cells", List.of(), "count", 1))));
        assertThrows(IllegalArgumentException.class, () -> Sightings.read(List.of(Map.of("block", LOG, "cells", List.of("1,2,3")))));
    }
}
