package com.vulpine.mcb.core.arena.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PlanLimitsTest {
    @Test
    void arenaNamesAreLowercaseWordsUpToThirtyTwo() {
        assertTrue(PlanLimits.ARENA_NAME.matcher("vault").matches());
        assertTrue(PlanLimits.ARENA_NAME.matcher("crash_site-2").matches());
        assertTrue(PlanLimits.ARENA_NAME.matcher("9lives").matches());
        assertTrue(PlanLimits.ARENA_NAME.matcher("a".repeat(32)).matches());
        assertFalse(PlanLimits.ARENA_NAME.matcher("a".repeat(33)).matches());
        assertFalse(PlanLimits.ARENA_NAME.matcher("").matches());
        assertFalse(PlanLimits.ARENA_NAME.matcher("Vault").matches());
        assertFalse(PlanLimits.ARENA_NAME.matcher("-dash").matches());
        assertFalse(PlanLimits.ARENA_NAME.matcher("two words").matches());
    }

    @Test
    void aPlanNameIsStricterThanAnArenaName() {
        // the validator wants a letter first and no dash; the registry takes both
        assertTrue(PlanLimits.ARENA_NAME.matcher("9lives").matches());
        assertTrue(PlanValidator.validate(TestPlans.good().withName("9lives")).stream().anyMatch(p -> p.contains("name")));
    }
}
