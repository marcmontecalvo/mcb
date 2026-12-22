package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GlidesTest {
    private static final Glides.Setup OPEN = new Glides.Setup(true, Glides.SKY_ROOM);
    private static final double FLOOR = 6.0;

    @Test
    void aHurtBotWithAThreatInMeleeRangeAndOpenSkyTakesOff() {
        assertTrue(Glides.escape(2.0, 4.0, FLOOR, OPEN, Glides.MIN_CHARGES));
        assertTrue(Glides.escape(Glides.MELEE, FLOOR, FLOOR, OPEN, 8), "the edges count");
    }

    @Test
    void aThreatBeyondMeleeRangeIsRunFromOrPearledNotFlownFrom() {
        assertFalse(Glides.escape(Glides.MELEE + 0.1, 4.0, FLOOR, OPEN, 3));
    }

    @Test
    void aBotAboveItsHealthFloorDoesNotSpendTheKitOnAnEscape() {
        assertFalse(Glides.escape(2.0, FLOOR + 0.5, FLOOR, OPEN, 3));
    }

    @Test
    void aRoofOrACaveCeilingMeansNoTakeoff() {
        assertFalse(Glides.escape(2.0, 4.0, FLOOR, new Glides.Setup(true, Glides.SKY_ROOM - 1), 3));
        assertFalse(Glides.escape(2.0, 4.0, FLOOR, Glides.Setup.NONE, 3));
    }

    @Test
    void noWingsOrTooFewChargesMeansNoTakeoff() {
        assertFalse(Glides.escape(2.0, 4.0, FLOOR, new Glides.Setup(false, Glides.SKY_ROOM), 3));
        assertFalse(Glides.escape(2.0, 4.0, FLOOR, OPEN, Glides.MIN_CHARGES - 1));
    }

    @Test
    void aSetupReadsItsRoomAsNonNegative() {
        assertThrows(IllegalArgumentException.class, () -> new Glides.Setup(true, -1));
    }
}
