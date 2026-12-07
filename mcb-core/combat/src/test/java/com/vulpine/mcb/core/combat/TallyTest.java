package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.vulpine.mcb.core.body.FightReport;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What an attack job did across the fights (and defences) it was split into. */
class TallyTest {
    private static FightReport report(int kills, int hits, int crits, double damage) {
        return new FightReport(kills, false, null, hits, crits, damage, 0, 0, 0.0, "");
    }

    @Test
    void theTallyAddsEachFightAndReportsTheJob() {
        Tally tally = new Tally(null);
        tally.add(report(1, 3, 1, 6.0));
        tally.add(report(0, 2, 0, 4.5));
        tally.add(report(0, 0, 0, 0.0));
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("outcome", "killed");
        expected.put("target", "Alex");
        expected.put("kills", 1);
        expected.put("hits", 5);
        expected.put("damage", 10.5);
        expected.put("crits", 1);
        expected.put("fights", 3);
        assertEquals(expected, tally.result("killed", "Alex"));
    }

    @Test
    void damageIsRoundedToATenthAsItIsAdded() {
        Tally tally = new Tally(null);
        for (int i = 0; i < 3; i++) tally.add(report(0, 0, 0, 0.1));
        assertEquals(0.3, tally.result("x", "y").get("damage"));
    }

    @Test
    void aTallyBelongsToOneJob() {
        Tally tally = new Tally("j-1");
        tally.add(report(0, 1, 0, 0));
        assertSame(tally, Tally.forJob(tally, "j-1"));
        Tally fresh = Tally.forJob(tally, "j-2");
        assertNotSame(tally, fresh);
        assertEquals(0, fresh.hits());
        assertEquals("j-2", fresh.job());
        assertNull(Tally.forJob(null, null).job());
    }
}
