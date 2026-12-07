package com.vulpine.mcb.core.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The adjustable defence settings: three hearts by default, every value inside its bounds. */
class DefensePolicyTest {
    private static final DefensePolicy POLICY = DefensePolicy.DEFAULT;

    @Test
    void theDefaultsKeepThreeHearts() {
        assertEquals(6, POLICY.floorHealth());
        assertEquals(12, POLICY.threatRadius());
        assertEquals(32, POLICY.allyRadius());
        assertEquals(64, POLICY.baseRadius());
        assertEquals(POLICY, DefensePolicy.parse(null));
        assertEquals(POLICY, DefensePolicy.parse(Map.of()));
    }

    @Test
    void settingsAreValidated() {
        assertEquals(10, DefensePolicy.parse(Map.of("floor_health", 10)).floorHealth());
        for (Map<String, Object> bad : java.util.List.<Map<String, Object>>of(
                Map.of("floor_health", 0), Map.of("floor_health", 20), Map.of("threat_radius", 0),
                Map.of("threat_radius", 40), Map.of("ally_radius", -1), Map.of("base_radius", 500),
                Map.of("floor_health", "six"), Map.of("bogus", 1))) {
            assertThrows(IllegalArgumentException.class, () -> DefensePolicy.parse(bad), bad.toString());
        }
        assertEquals("defense floor_health must be a number from 1 to 19",
                assertThrows(IllegalArgumentException.class, () -> DefensePolicy.parse(Map.of("floor_health", 0))).getMessage());
        Map<String, Object> two = new HashMap<>();
        two.put("zeta", 1);
        two.put("bogus", 1);
        assertEquals("unknown defense settings: bogus, zeta",
                assertThrows(IllegalArgumentException.class, () -> DefensePolicy.parse(two)).getMessage());
    }

    @Test
    void settingsRoundTripAndChange() {
        DefensePolicy changed = POLICY.with(Map.of("floor_health", 8, "threat_radius", 16));
        assertEquals(8, changed.floorHealth());
        assertEquals(16, changed.threatRadius());
        assertEquals(changed, DefensePolicy.parse(changed.toMap()));
        assertThrows(IllegalArgumentException.class, () -> POLICY.with(Map.of("floor_health", 99)));
    }
}
