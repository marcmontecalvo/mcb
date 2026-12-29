package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What the report says of one body: its counts, why it failed, its chest trips and where its ticks went in each phase. */
class WorkerStatsTest {
    private final WorkerStats stats = new WorkerStats();

    private Map<?, ?> phase(String name) { return (Map<?, ?>) ((Map<?, ?>) stats.snapshot().get("phases")).get(name); }

    @Test
    void aBodyThatDidNothingYetReportsZeros() {
        var told = stats.snapshot();
        for (var count : List.of("placed", "broken", "already", "fetches", "empty_fetches", "stalls")) {
            assertEquals(0, told.get(count), count);
        }
        for (var ticks : List.of("idle_ticks", "walk_ticks", "act_ticks", "fetch_ticks")) assertEquals(0L, told.get(ticks), ticks);
        assertEquals(Map.of(), told.get("failed"));
        assertEquals(Map.of(), told.get("phases"));
    }

    @Test
    void failuresAreCountedByReason() {
        for (var reason : List.of("unreachable", "out_of_reach", "unreachable")) stats.failure(reason);
        assertEquals(Map.of("unreachable", 2, "out_of_reach", 1), stats.snapshot().get("failed"));
    }

    @Test
    void ticksEditsAndChestTripsGoToThePhaseTheyWereSpentIn() {
        stats.phase(Phase.STRUCTURE);
        stats.count(WorkerStats.Use.WALK);
        stats.count(WorkerStats.Use.ACT);
        stats.placed();
        stats.fetching();
        stats.count(WorkerStats.Use.FETCH);
        stats.phase(Phase.DETAILS);
        stats.task = "no_work";
        stats.count(WorkerStats.Use.IDLE);
        stats.broken();
        stats.stalled();

        var structure = phase(Phase.STRUCTURE.text());
        assertEquals(List.of(1L, 1L, 1L, 0L), List.of(structure.get("walk_ticks"), structure.get("act_ticks"),
            structure.get("fetch_ticks"), structure.get("idle_ticks")));
        assertEquals(List.of(1, 0, 1, 0), List.of(structure.get("placed"), structure.get("broken"),
            structure.get("fetches"), structure.get("stalls")));
        var details = phase(Phase.DETAILS.text());
        assertEquals(List.of(1L, 0, 1, 1), List.of(details.get("idle_ticks"), details.get("placed"), details.get("broken"),
            details.get("stalls")));
        assertEquals(Map.of("no_work", 1L), details.get("waits"));
        var whole = stats.snapshot();
        assertEquals(List.of(1, 1, 1, 1), List.of(whole.get("placed"), whole.get("broken"), whole.get("fetches"), whole.get("stalls")));
    }
}
