package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.world.Cell;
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
}
