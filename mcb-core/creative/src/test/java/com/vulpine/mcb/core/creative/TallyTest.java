package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TallyTest {
    @Test
    void everyTickCountsOnce() {
        Tally tally = new Tally();
        tally.add(Tally.Doing.PLACING, false);
        tally.add(Tally.Doing.PLACING, true);
        tally.add(Tally.Doing.TO_STAND, false);
        tally.failed(Tally.Doing.PLACING);
        tally.flight();
        assertEquals(3, tally.total());
        assertEquals(1, tally.report().get("placing"));
        assertEquals(1, tally.report().get("failed"));
        assertEquals(1, tally.report().get("of_detours"));
        assertEquals(1, tally.report().get("flights"));
    }
}
