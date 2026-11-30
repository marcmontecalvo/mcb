package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The demo scenarios run end to end with the real rules chosen at build time. */
class ReachRulesScenarioTest {
    private final SimRules reach = ReachRules.fromPack(ReachRulesTest.pack(), SimCosts.measured().reach());

    @Test
    void clearFarFinishesWithTheRealRules() {
        Bench.Result r = Bench.run(DemoScenarios.clearFar(reach), 1, 3);
        assertTrue(r.rows().stream().allMatch(Bench.Row::done), r.table());
        assertTrue(r.speedup(3) > 2.0, r.table());
    }

    @Test
    void clearQueueFinishesWithTheRealRules() {
        Bench.Result r = Bench.run(DemoScenarios.clearQueue(reach), 1);
        assertTrue(r.rows().get(0).done(), r.table());
    }

    @Test
    void theRulesChosenAreTheOnesTheSimulationUses() {
        Simulation sim = DemoScenarios.named("clear-far", reach).build(2);
        assertTrue(sim.rules() == reach);
        assertTrue(DemoScenarios.clearFar().build(1).rules() instanceof BasicRules, "the default is unchanged");
        assertEquals("clear-queue", DemoScenarios.named("clear-queue", reach).name());
    }
}
