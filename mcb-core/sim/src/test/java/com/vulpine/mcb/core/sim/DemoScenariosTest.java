package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DemoScenariosTest {
    @Test
    void namesAndLookupAgree() {
        assertEquals(List.of("clear-far", "clear-queue"), DemoScenarios.names());
        for (String name : DemoScenarios.names()) assertEquals(name, DemoScenarios.named(name).name());
        assertEquals("clear-far", DemoScenarios.clearFar().name());
        assertEquals("clear-queue", DemoScenarios.clearQueue().name());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> DemoScenarios.named("nope"));
        assertTrue(e.getMessage().contains("clear-far") && e.getMessage().contains("clear-queue"), e.getMessage());
    }

    @Test
    void bodiesAreNamedAndCarryTools() {
        for (String name : DemoScenarios.names()) {
            Simulation sim = DemoScenarios.named(name).build(4);
            assertEquals(List.of("bot-1", "bot-2", "bot-3", "bot-4"),
                sim.bodies().stream().map(SimBody::id).toList());
            for (SimBody b : sim.bodies()) {
                assertEquals(1, b.items().count("minecraft:iron_shovel"));
                assertEquals(1, b.items().count("minecraft:iron_pickaxe"));
            }
            assertEquals(List.of("clear"), sim.hub().running());
        }
    }

    @Test
    void clearFarScalesAlmostLinearly() {
        Bench.Result r = Bench.run(DemoScenarios.clearFar(), 1, 2, 3);
        assertTrue(r.speedup(3) >= 2.5, r.table());
        assertTrue(r.speedup(2) > 1.5, r.table());
        for (Bench.Row row : r.rows()) {
            assertTrue(row.done(), r.table());
            assertEquals(Bench.Row.class, row.getClass());
            // Two bodies share the third patch: one can stand on the other's ray, or reach a cell the
            // other just broke. The job then takes another cell. Alone, or with a patch each, never.
            boolean shares = row.bodies() == 2;
            Set<String> allowed = shares
                ? Set.of(SimReasons.NO_SPOT, SimReasons.ENTITY_IN_WAY, SimReasons.NOTHING_TO_BREAK)
                : Set.of(SimReasons.NO_SPOT);
            assertTrue(allowed.containsAll(row.result().failures().keySet()), r.table());
            assertTrue(row.result().failures().values().stream().mapToInt(Integer::intValue).sum() <= 3, r.table());
        }
    }

    @Test
    void clearQueueAddsNothingBecauseOnlyOneSpotSeesTheWork() {
        Bench.Result queue = Bench.run(DemoScenarios.clearQueue(), 1, 3);
        Bench.Result far = Bench.run(DemoScenarios.clearFar(), 1, 3);
        assertTrue(queue.speedup(3) <= 1.6, queue.table());
        assertTrue(queue.speedup(3) < far.speedup(3) - 1, queue.table());
        // The explanation in the javadoc, measured: one body does every action that works.
        SimResult three = queue.rows().get(1).result();
        assertEquals(36, three.bodies().get("bot-1").acting());
        assertEquals(0, three.bodies().get("bot-2").acting());
        assertEquals(0, three.bodies().get("bot-3").acting());
        assertFalse(three.failures().isEmpty());
        // no stand at all, or the one there is and nobody else gets to it
        assertTrue(Set.of(SimReasons.NO_SPOT, SimReasons.UNREACHABLE).containsAll(three.failures().keySet()), three.table());
    }

    @Test
    void moreBodiesThanPatchesStillFinish() {
        Bench.Result r = Bench.run(DemoScenarios.clearFar(), 1, 5);
        assertTrue(r.rows().get(1).done(), r.table());
        assertTrue(r.speedup(5) > 2.5, r.table());
    }
}
