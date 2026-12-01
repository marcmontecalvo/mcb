package com.vulpine.mcb.core.gather;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** A bill that is more than the pack holds: the job brings what the pack takes and ends short, it never overfills. */
class BillLargerThanPackTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);

    private void field(int logs) {
        for (int i = 0; i < logs; i++) rig.put(2 + i % 12, 64, -6 + i / 12, LOG);
    }

    @Test
    void aBillOfTwoStacksFillsOnePackSlotAndEndsShort() {
        bot.maxSlots = 1;
        field(100);
        rig.start(Map.of("want", Map.of(LOG, 100))).run(20000);
        assertEquals("missing", rig.stop());
        assertEquals(List.of(Map.of("item", LOG, "reason", "inventory_full")), rig.missing());
        assertEquals(64, bot.count(LOG));
        assertEquals(0, bot.asked("drop"), bot.log.toString());
    }

    @Test
    void thePackIsNeverAskedForMoreThanItHolds() {
        bot.maxSlots = 2;
        field(150);
        rig.start(Map.of("want", Map.of(LOG, 150))).run(20000);
        assertEquals(128, bot.count(LOG));
        assertEquals(List.of(Map.of("item", LOG, "reason", "inventory_full")), rig.missing());
    }
}
