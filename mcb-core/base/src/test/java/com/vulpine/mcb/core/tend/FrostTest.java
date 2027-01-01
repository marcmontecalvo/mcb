package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FrostTest {
    @ParameterizedTest
    @CsvSource({
        "minecraft:water[level=1], minecraft:brittle_ice[age=0], minecraft:blue_ice, 1, 0, true",
        "minecraft:water[level=0], minecraft:brittle_ice[age=2], minecraft:blue_ice, 0, 0, true",
        "minecraft:water[level=1], minecraft:brittle_ice[age=0], minecraft:packed_ice, 1, 0, false",
        "minecraft:water[level=1], minecraft:brittle_ice[age=0], minecraft:blue_ice, 0, 1, false",
        "minecraft:water[level=1], minecraft:ice, minecraft:blue_ice, 1, 0, false",
        "minecraft:water[level=1], , minecraft:blue_ice, 1, 0, false",
        "minecraft:stone, minecraft:brittle_ice[age=0], minecraft:blue_ice, 1, 0, false"})
    void waterBesideBlueIceIsBrittleIce(String want, String have, String beside, int dx, int dy, boolean right) {
        Cell c = new Cell(4, 5, 6), there = c.offset(dx, dy, dx == 0 && dy == 0 ? -1 : 0);
        assertEquals(right, Frost.settled(want, have, c, at -> at.equals(there) ? beside : null));
    }

    /** Water from a source two cells off runs over a hopper and down beside blue ice: that source is what keeps the ice there. */
    @Test
    void theIceComesBackAsLongAsItsSourceRuns() {
        Cell ice = new Cell(0, 0, 0), source = new Cell(0, 1, 2);
        Map<Cell, String> world = new HashMap<>(Map.of(ice, "minecraft:brittle_ice[age=0]", new Cell(1, 0, 0), "minecraft:blue_ice",
            new Cell(0, 1, 0), "minecraft:brittle_ice[age=1]", new Cell(0, 1, 1), "minecraft:water[level=1]", source, "minecraft:water[level=0]"));
        assertEquals(source, Frost.source(ice, world::get));
        assertNull(Frost.source(new Cell(0, 1, 0), world::get), "no blue ice beside it");
        world.put(source, "minecraft:stone");
        assertNull(Frost.source(ice, world::get), "nothing runs in");
    }
}
