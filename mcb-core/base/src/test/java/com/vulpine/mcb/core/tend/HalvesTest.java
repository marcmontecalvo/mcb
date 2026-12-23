package com.vulpine.mcb.core.tend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Tall plants that a schematic cut in two. */
class HalvesTest {
    private static Map<Cell, String> of(String low, String high) {
        Map<Cell, String> out = new LinkedHashMap<>();
        out.put(new Cell(0, 0, 0), low);
        out.put(new Cell(0, 1, 0), high);
        return out;
    }

    private static void mended(String low, String high, String lowNow, String highNow) {
        assertEquals(of(lowNow, highNow), Halves.mend(of(low, high)));
    }

    @Test
    void aLowerHalfAloneIsTheShortPlant() {
        mended("minecraft:tall_grass[half=lower]", "minecraft:stone", "minecraft:short_grass", "minecraft:stone");
        mended("minecraft:large_fern[half=lower]", "minecraft:air", "minecraft:fern", "minecraft:air");
        mended("minecraft:tall_seagrass[half=lower]", "minecraft:water[level=0]", "minecraft:seagrass", "minecraft:water[level=0]");
        mended("minecraft:sunflower[half=lower]", "minecraft:air", "minecraft:air", "minecraft:air");
    }

    @Test
    void anUpperHalfAloneIsNothing() {
        mended("minecraft:stone", "minecraft:tall_grass[half=upper]", "minecraft:stone", "minecraft:air");
        mended("minecraft:sand", "minecraft:tall_seagrass[half=upper]", "minecraft:sand", "minecraft:water[level=0]");
    }

    @Test
    void wholePlantsAndDoorsStay() {
        var whole = of("minecraft:tall_grass[half=lower]", "minecraft:tall_grass[half=upper]");
        assertSame(whole, Halves.mend(whole));
        var door = of("minecraft:oak_door[half=lower]", "minecraft:air");
        assertSame(door, Halves.mend(door));
    }
}
