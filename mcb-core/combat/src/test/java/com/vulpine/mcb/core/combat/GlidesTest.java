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
        assertTrue(Glides.escape(2.0, 4.0, FLOOR, OPEN, Glides.MIN_CHARGES, Glides.MIN_ROCKETS));
        assertTrue(Glides.escape(Glides.MELEE, FLOOR, FLOOR, OPEN, 8, Glides.MIN_ROCKETS), "the edges count");
    }

    @Test
    void aThreatBeyondMeleeRangeIsRunFromOrPearledNotFlownFrom() {
        assertFalse(Glides.escape(Glides.MELEE + 0.1, 4.0, FLOOR, OPEN, 3, Glides.MIN_ROCKETS));
    }

    @Test
    void aBotAboveItsHealthFloorDoesNotSpendTheKitOnAnEscape() {
        assertFalse(Glides.escape(2.0, FLOOR + 0.5, FLOOR, OPEN, 3, Glides.MIN_ROCKETS));
    }

    @Test
    void aRoofOrACaveCeilingMeansNoTakeoff() {
        assertFalse(Glides.escape(2.0, 4.0, FLOOR, new Glides.Setup(true, Glides.SKY_ROOM - 1), 3, Glides.MIN_ROCKETS));
        assertFalse(Glides.escape(2.0, 4.0, FLOOR, Glides.Setup.NONE, 3, Glides.MIN_ROCKETS));
    }

    @Test
    void noWingsOrTooFewChargesMeansNoTakeoff() {
        assertFalse(Glides.escape(2.0, 4.0, FLOOR, new Glides.Setup(false, Glides.SKY_ROOM), 3, Glides.MIN_ROCKETS));
        assertFalse(Glides.escape(2.0, 4.0, FLOOR, OPEN, Glides.MIN_CHARGES - 1, Glides.MIN_ROCKETS));
    }

    @Test
    void withoutARocketThereIsNoHeightToThrowFromSoNoTakeoff() {
        assertFalse(Glides.escape(2.0, 4.0, FLOOR, OPEN, 3, Glides.MIN_ROCKETS - 1), "the wings alone only reach a metre over flat ground");
    }

    @Test
    void aSetupReadsItsRoomAsNonNegative() {
        assertThrows(IllegalArgumentException.class, () -> new Glides.Setup(true, -1));
    }
}
