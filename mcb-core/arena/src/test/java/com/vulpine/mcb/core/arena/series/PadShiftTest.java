package com.vulpine.mcb.core.arena.series;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

class PadShiftTest {
    @Test
    void aMatchWithNoSeriesOrTheFirstMatchStartsWhereItAlwaysDid() {
        assertEquals(0, PadShift.of(null, 5, "red", 10));
        assertEquals(0, PadShift.of("s", 3, "red", 1));
        assertEquals(0, PadShift.of("s", 3, "red", 0));
    }

    @Test
    void theSameSeriesMatchAndSideAlwaysShiftTheSame() {
        assertEquals(PadShift.of("s1", 4, "blue", 10), PadShift.of("s1", 4, "blue", 10));
    }

    @Test
    void successiveMatchesOpenFromDifferentPads() {
        var seen = new HashSet<Integer>();
        for (int m = 1; m <= 10; m++) seen.add(PadShift.of("s1", m, "red", 10));
        assertTrue(seen.size() == 10, "shifts " + seen);
        for (int m = 2; m <= 10; m++) assertNotEquals(PadShift.of("s1", m - 1, "red", 10), PadShift.of("s1", m, "red", 10));
    }

    @Test
    void theShiftStaysInsideTheSidesPads() {
        for (int pads = 2; pads <= 12; pads++)
            for (int m = 1; m <= 30; m++) {
                int s = PadShift.of("x", m, "blue", pads);
                assertTrue(s >= 0 && s < pads);
            }
    }
}
