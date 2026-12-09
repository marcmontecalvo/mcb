package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Vitals;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Vanilla-aligned oxygen budget, Respiration enchantment variance, and water-breathing checks. */
class BreathTest {
    @Test
    void fullDefaultsMatchVanillaPlayerAir() {
        Breath.Body full = Breath.Body.FULL;
        assertEquals(Breath.MAX_AIR, full.air());
        assertEquals(Breath.MAX_AIR, full.maxAir());
        assertEquals(0.0, full.oxygenBonus(), 1e-9);
        assertFalse(full.waterBreathing());
        assertEquals(0, full.waterBreathingTicks());
        assertFalse(full.breathesUnderwater());
        assertEquals(full, full.atFullAir());
        assertEquals(120, full.withAir(120).air());
    }

    @Test
    void fromReadsWaterBreathingConduitAndNautilusEffects() {
        Vitals infiniteWb = Vitals.FULL.withEffects(List.of(
            new Vitals.Effect("minecraft:water_breathing", 0, -1),
            new Vitals.Effect("minecraft:conduit_power", 0, 200)));
        Breath.Body inf = Breath.Body.from(150, 300, 0, infiniteWb);
        assertTrue(inf.waterBreathing());
        assertEquals(-1, inf.waterBreathingTicks());
        assertTrue(inf.breathesUnderwater());

        Vitals finiteCombo = Vitals.FULL.withEffects(List.of(
            new Vitals.Effect("minecraft:conduit_power", 0, 80),
            new Vitals.Effect("minecraft:breath_of_the_nautilus", 0, 180)));
        Breath.Body finite = Breath.Body.from(120, 300, 2.0, finiteCombo);
        assertTrue(finite.waterBreathing());
        assertEquals(180, finite.waterBreathingTicks());
        assertEquals(2.0, finite.oxygenBonus(), 1e-9);
        assertTrue(finite.breathesUnderwater());

        Vitals shortWb = Vitals.FULL.withEffects(List.of(
            new Vitals.Effect("minecraft:water_breathing", 0, Breath.RESERVE_AIR)));
        assertFalse(Breath.Body.from(120, 300, 0, shortWb).breathesUnderwater());
    }

    @Test
    void airCostHandlesPlainTimedEffectsAndRespirationUpperBound() {
        Breath.Body plain = Breath.Body.FULL;
        assertEquals(0.0, plain.airCost(0), 1e-9);
        assertEquals(0.0, plain.airCost(-5), 1e-9);
        assertEquals(140.0, plain.airCost(140), 1e-9);

        Breath.Body wbLong = Breath.Body.from(300, 300, 0,
            Vitals.FULL.withEffects(List.of(new Vitals.Effect("minecraft:water_breathing", 0, 140 + Breath.RESERVE_AIR))));
        assertEquals(0.0, wbLong.airCost(140), 1e-9);

        Breath.Body wbShort = Breath.Body.from(300, 300, 0,
            Vitals.FULL.withEffects(List.of(new Vitals.Effect("minecraft:water_breathing", 0, 100))));
        assertEquals(0.0, wbShort.airCost(90), 1e-9);
        assertEquals(60.0, wbShort.airCost(160), 1e-9);

        Breath.Body resp3 = new Breath.Body(300, 300, 3.0, false, 0);
        double exposed = 200.0;
        double p = 1.0 / (1.0 + 3.0);
        double expected = exposed * p + 3.0 * Math.sqrt(exposed * p * (1.0 - p));
        assertEquals(expected, resp3.airCost(exposed), 1e-9);
        assertTrue(resp3.airCost(exposed) < plain.airCost(exposed));
    }

    @Test
    void leavesShortfallPossibleAtFullAndMustSurfaceFollowReserveAndDepth() {
        Breath.Body low = Breath.Body.FULL.withAir(150);
        // Reserve = 40 -> 150 - 100 = 50 >= 40 (ok); 150 - 120 = 30 < 40 (short by 10).
        assertTrue(Breath.leaves(low, 100));
        assertEquals(0, Breath.shortfall(low, 100));
        assertFalse(Breath.leaves(low, 120));
        assertEquals(10, Breath.shortfall(low, 120));
        assertTrue(Breath.possibleAtFull(low, 120));

        // 280 submerged ticks at full 300 air leaves 20 < 40 reserve -> impossible without gear.
        assertFalse(Breath.possibleAtFull(Breath.Body.FULL, 280));
        assertTrue(Breath.possibleAtFull(new Breath.Body(100, 300, 3.0, false, 0), 280));

        // Custom small maxAir scales reserve down to maxAir / 3.
        Breath.Body small = new Breath.Body(90, 90, 0, false, 0);
        assertTrue(Breath.leaves(small, 60));
        assertFalse(Breath.leaves(small, 61));

        // mustSurface protects emergency reserve + ascent cost.
        double ascent = 80; // 10 blocks * 8 ticks/block
        assertTrue(Breath.mustSurface(Breath.Body.FULL.withAir(Breath.EMERGENCY_RESERVE + 80), ascent));
        assertFalse(Breath.mustSurface(Breath.Body.FULL.withAir(Breath.EMERGENCY_RESERVE + 81), ascent));

        // Unreachable air (infinite ascentTicks) only trips emergency threshold <= maxAir / 3.
        assertFalse(Breath.mustSurface(Breath.Body.FULL.withAir(250), Double.POSITIVE_INFINITY));
        assertTrue(Breath.mustSurface(Breath.Body.FULL.withAir(100), Double.POSITIVE_INFINITY));

        // Water breathing prevents mustSurface even at low air.
        Breath.Body wb = Breath.Body.from(10, 300, 0,
            Vitals.FULL.withEffects(List.of(new Vitals.Effect("minecraft:water_breathing", 0, -1))));
        assertFalse(Breath.mustSurface(wb, 200));
    }
}
