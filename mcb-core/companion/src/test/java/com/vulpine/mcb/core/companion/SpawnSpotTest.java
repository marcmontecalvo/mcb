package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** Where a companion comes into the world, and where it comes back after it was lost or died. */
class SpawnSpotTest {
    private static final Cell SAVED = new Cell(1, 64, 1);
    private static final Cell GOOD = new Cell(2, 65, 2);
    private static final Cell WORLD = new Cell(0, 70, 0);

    @Test
    void aStartGoesWhereTheBodyWasSavedElseToTheWorldSpawn() {
        assertEquals(SAVED, SpawnSpot.start(SAVED, WORLD));
        assertEquals(WORLD, SpawnSpot.start(null, WORLD));
    }

    @Test
    void aStartWithNeitherHasNoSpotAndTheCallerSaysWhy() {
        assertNull(SpawnSpot.start(null, null));
    }

    @Test
    void aBodyThatDiedComesBackAtTheWorldSpawnLikeAVanillaPlayer() {
        assertEquals(WORLD, SpawnSpot.back(true, WORLD, GOOD, SAVED));
    }

    @Test
    void aBodyThatDiedWithNoWorldSpawnFallsBackToTheLastGoodThenTheSaved() {
        assertEquals(GOOD, SpawnSpot.back(true, null, GOOD, SAVED));
        assertEquals(SAVED, SpawnSpot.back(true, null, null, SAVED));
    }

    @Test
    void aBodyThatLeftWithoutDyingComesBackWhereItWas() {
        assertEquals(GOOD, SpawnSpot.back(false, WORLD, GOOD, SAVED));
        assertEquals(SAVED, SpawnSpot.back(false, WORLD, null, SAVED));
        assertEquals(WORLD, SpawnSpot.back(false, WORLD, null, null), "with nothing kept, the world spawn");
    }

    @Test
    void nothingToGoBackToIsNull() {
        assertNull(SpawnSpot.back(true, null, null, null));
        assertNull(SpawnSpot.back(false, null, null, null));
    }

    @Test
    void theDeathLineSaysWhereTheThingsLie() {
        assertEquals("I died at 3 64 -7; my things are there (place 'death'). I'm back.",
            SpawnSpot.deathLine(new Cell(3, 64, -7)));
        assertEquals("I died; my things are there (place 'death'). I'm back.", SpawnSpot.deathLine(null));
    }
}
