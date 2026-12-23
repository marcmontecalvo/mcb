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
        expected.put("shots", 0);
        expected.put("damage_taken", 0.0);
        expected.put("hurt_by", Map.of());
        expected.put("health_end", null);
        assertEquals(expected, tally.result("killed", "Alex"));
    }

    private static FightReport hurt(int shots, Double health, Map<String, Double> hurtBy) {
        return new FightReport(0, false, null, 0, 0, 0.0, shots, 0, 0.0, "",
                new FightReport.Details(health, "", 0, 0, 0, Map.of(), hurtBy, null, Map.of(), java.util.List.of()));
    }

    @Test
    void whatTheFightsCostTheBodyIsReportedApartFromTheDamageItDealt() {
        Tally tally = new Tally(null);
        tally.add(hurt(2, 14.0, Map.of("wither_skull", 5.04)));
        tally.add(hurt(3, 6.5, Map.of("wither_skull", 3.0, "wither", 1.0)));
        tally.add(hurt(0, null, Map.of()));
        Map<String, Object> result = tally.result("killed", "wither");
        assertEquals(5, result.get("shots"));
        assertEquals(9.0, result.get("damage_taken"));
        assertEquals(Map.of("wither_skull", 8.0, "wither", 1.0), result.get("hurt_by"));
        assertEquals(6.5, result.get("health_end"));
        assertEquals(0.0, result.get("damage"));
    }

    @Test
    void killsAreAlsoCountedByType() {
        Tally tally = new Tally(null);
        assertNull(tally.result("x", "y").get("kill_types"));
        tally.add(killed(Map.of("minecraft:end_crystal", 1)));
        tally.add(killed(Map.of("minecraft:end_crystal", 2, "minecraft:ender_dragon", 1)));
        assertEquals(
                Map.of("minecraft:end_crystal", 3, "minecraft:ender_dragon", 1),
                tally.result("x", "y").get("kill_types"));
    }

    private static FightReport killed(Map<String, Integer> types) {
        int kills = types.values().stream().mapToInt(Integer::intValue).sum();
        return new FightReport(kills, false, null, 0, 0, 0.0, 0, 0, 0.0, "",
                new FightReport.Details(20.0, "", 0, 0, 0, types, Map.of(), null, Map.of(), java.util.List.of()));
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
