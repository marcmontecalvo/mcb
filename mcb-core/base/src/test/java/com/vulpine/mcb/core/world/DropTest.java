package com.vulpine.mcb.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What a stack lying in the world says of itself: where it is, and whether it has come to where it will be had. */
class DropTest {
    private static final String BREAD = "minecraft:bread";

    @Test
    void aStackOnTheGroundIsSettled() {
        assertTrue(new Drop("a", BREAD, 1, 0, 64, 0, true).settled());
        assertFalse(new Drop("a", BREAD, 1, 0, 64, 0, true).inWater());
    }

    @Test
    void aStackFallingThroughTheAirIsNotSettled() {
        assertFalse(new Drop("a", BREAD, 1, 0, 64, 0, false).settled());
        assertFalse(new Drop("a", BREAD, 1, 0, 64, 0, false, 100).settled());
    }

    @Test
    void aStackFloatingInWaterIsSettledForItIsAsLowAsItWillGetAndItBobsThere() {
        var floating = Drop.afloat("a", BREAD, 1, 0, 62.7, 0);
        assertFalse(floating.onGround());
        assertTrue(floating.inWater());
        assertTrue(floating.settled());
        assertEquals(new Cell(0, 62, 0), floating.cell());
    }

    @Test
    void theConstructorsThatKnowNothingOfWaterSayDry() {
        assertFalse(new Drop("a", BREAD, 1, 0, 64, 0).inWater());
        assertEquals(Drop.UNKNOWN_LIFETIME, new Drop("a", BREAD, 1, 0, 64, 0, false).ticksLeft());
        var timed = new Drop("a", BREAD, 1, 0, 64, 0, true, 300);
        assertEquals(300, timed.ticksLeft());
        assertFalse(timed.inWater());
    }

    @Test
    void aFullConstructorCarriesEverything() {
        var d = new Drop("a", BREAD, 2, 1, 2, 3, false, 40, true);
        assertTrue(d.inWater());
        assertEquals(40, d.ticksLeft());
        assertTrue(d.settled());
    }

    @Test
    void aStackNeedsACountAndAPlausibleLifetime() {
        assertThrows(IllegalArgumentException.class, () -> new Drop("a", BREAD, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Drop("a", BREAD, 1, 0, 0, 0, true, -2));
    }
}
