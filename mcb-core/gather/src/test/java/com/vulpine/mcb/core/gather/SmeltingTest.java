package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** The job keeps the record of what cooks, so a batch outlives whoever loaded it. */
class SmeltingTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);

    private Cell loadFurnace(int raw) {
        bot.give(FURNACE, 1).give(RAW, raw).give(COAL, raw);
        rig.start(Map.of("want", Map.of(IRON, raw)));
        rig.until(() -> !(bot.asked("furnace LOAD") == 0));
        rig.tick();
        rig.tick();
        return rig.furnaces.keySet().iterator().next();
    }

    private List<Map<String, Object>> waits() {
        return rig.hub.events(0).stream().filter(e -> e.type().equals("job_wait")).map(e -> e.data()).toList();
    }

    @SuppressWarnings("unchecked")
    private long readyTick() {
        var furnaces = (List<Map<String, Object>>) rig.state().get("furnaces");
        return ((Number) furnaces.getFirst().get("ready_tick")).longValue();
    }

    @Test
    void aCookingBatchIsOneDeclaredWait() {
        Cell furnace = loadFurnace(8);
        rig.run(300);
        var waits = waits();
        assertEquals(1, waits.size(), waits.toString());
        assertEquals(Map.of("body", "bot", "reason", "furnace_cooking", "end", readyTick(), "cell", furnace.text()),
            waits.getFirst());
    }

    @Test
    void aWaitThatChangesIsDeclaredAgain() {
        Cell furnace = loadFurnace(2);
        long first = readyTick();
        rig.furnaces.get(furnace).started += 100; // the furnace cooks slower than the job reckoned
        rig.until(() -> waits().size() > 1);
        var waits = waits();
        assertEquals(2, waits.size(), waits.toString());
        assertEquals(first, waits.getFirst().get("end"));
        assertEquals("furnace_cooking", waits.getLast().get("reason"));
        assertEquals(readyTick(), waits.getLast().get("end"));
        assertTrue(readyTick() > first);
        assertEquals("done", rig.run(800).stop());
    }

    @Test
    void furnaceStaysClaimedThroughALongCook() {
        Cell furnace = loadFurnace(8);
        for (int i = 0; i < 1500; i++) {
            rig.tick();
            assertTrue(rig.hub.claims().heldByOther(ClaimKey.zone("furnace:" + furnace.text()), "other", rig.now));
        }
        assertEquals("done", rig.run(400).stop());
        assertEquals(0, rig.hub.claims().size());
    }

    @Test
    void anotherBodyCollectsWhatALeavingBodyLoaded() {
        loadFurnace(4);
        var second = rig.body("second", 5, 5);
        rig.hub.join("g", second);
        rig.run(50);
        rig.hub.leave("g", "bot");
        assertEquals("done", rig.run(1500).stop());
        assertEquals(4, second.count(IRON));
    }

    @Test
    void aFailedWalkBackToTheFurnaceKeepsTheBatch() {
        Cell furnace = loadFurnace(1);
        bot.unreachable.add(furnace);
        rig.run(250);
        bot.unreachable.clear();
        assertEquals("done", rig.run(400).stop());
        assertEquals(1, bot.count(IRON));
    }

    /**
     * A batch that is done but cannot be fetched is no cooking wait: a declared wait stops the stall clock, and house-large
     * run 20261207T002756705445Z waited "furnace_cooking" for half an hour between walks that all ended boxed_in.
     */
    @Test
    void aFurnaceThatCannotBeReachedEndsTheJobWithTheReason() {
        // A second smelt waits for the one furnace, so the job has a smelting step left while the batch cannot be fetched.
        bot.give(FURNACE, 1).give(RAW, 1).give(COBBLE, 1).give(COAL, 2);
        rig.start(Map.of("want", Map.of(IRON, 1, STONE, 1), "explore_cap", 0));
        rig.until(() -> bot.asked("furnace LOAD") > 0);
        rig.tick();
        rig.tick();
        Cell furnace = rig.furnaces.keySet().iterator().next();
        long ready = readyTick();
        bot.unreachable.add(furnace);
        rig.run(4000);
        assertEquals("stalled", rig.stop(), rig.hub.events(0).toString());
        // While it cooks the wait is said once, with the furnace's own end, however often the body looks again.
        var cooking = waits().stream().filter(w -> w.get("reason").equals("furnace_cooking")).toList();
        assertEquals(1, cooking.size(), cooking.toString());
        assertEquals(ready, ((Number) cooking.getFirst().get("end")).longValue());
        var stalled = rig.hub.events(0).stream().filter(e -> e.type().equals("job_worker_stalled")).toList();
        assertEquals(1, stalled.size());
        assertTrue(String.valueOf(stalled.getFirst().data().get("reason")).contains("unreachable"), stalled.toString());
    }

    @Test
    void aForeignFurnaceIsLeftAloneAndAnotherPlaced() {
        bot.give(FURNACE, 2).give(RAW, 1).give(COAL, 1);
        rig.start(Map.of("want", Map.of(IRON, 1)));
        rig.until(() -> !(rig.furnaces.isEmpty()));
        var foreign = rig.furnaces.values().iterator().next();
        foreign.input = "minecraft:raw_gold";
        foreign.inputs = 5;
        assertEquals("done", rig.run(800).stop());
        assertEquals(2, rig.furnaces.size());
        assertEquals(5, foreign.inputs);
    }

    @Test
    void explorationGoesOnWhileAFurnaceCooks() {
        bot.give(FURNACE, 1).give(RAW, 8).give(COAL, 8);
        rig.start(Map.of("want", Map.of(IRON, 8, LOG, 1), "explore_cap", 16)).run(1200);
        assertTrue(rig.running());
        assertTrue(bot.asked("goTo") > 8, bot.log.toString());
        rig.run(1500);
        assertEquals("missing", rig.stop());
        assertEquals(Map.of(IRON, 8), rig.have());
        assertEquals(List.of(Map.of("item", LOG, "reason", "no_source_in_view")), rig.missing());
        assertTrue(rig.failed("bot").get("no_source_in_view") < 20, rig.failed("bot").toString());
    }

    @Test
    void aFailingStepNeverAbandonsTheBatch() {
        bot.give(FURNACE, 1).give(RAW, 4).give(COAL, 4).give(PICKAXE, 1);
        bot.breakFails.put(STONE, "blocked");
        rig.put(3, 64, 3, STONE).start(Map.of("want", Map.of(IRON, 4, COBBLE, 1), "explore_cap", 8)).run(4000);
        assertEquals("missing", rig.stop());
        assertEquals(Map.of(IRON, 4), rig.have());
        assertTrue(bot.asked("break") < 20, "attempts " + bot.asked("break"));
    }

    private ActingBody handOver(String at) {
        bot.give(FURNACE, 1).give(RAW, 2).give(COAL, 2);
        rig.start(Map.of("want", Map.of(IRON, 2)));
        rig.until(() -> bot.asked("furnace LOAD") > 0);
        var second = rig.body("second", 5, 5);
        second.give(RAW, 2).give(COAL, 2);
        rig.hub.join("g", second);
        rig.until(() -> bot.log.getLast().startsWith(at));
        rig.hub.leave("g", "bot");
        rig.bodies.remove("bot");
        return second;
    }

    @Test
    void aBodyThatLeavesWhileItLoadsLeavesNoLock() {
        var second = handOver("furnace LOAD");
        assertEquals("done", rig.run(3000).stop(), rig.missing().toString());
        assertEquals(2, second.count(IRON));
    }

    @Test
    void aBodyThatLeavesWhileItCollectsLeavesTheBatch() {
        var second = handOver("furnace TAKE");
        assertEquals("done", rig.run(3000).stop(), rig.missing().toString());
        assertEquals(2, second.count(IRON));
    }

    @Test
    void aBodyThatLeavesBeforeItLoadsFreesTheFurnace() {
        bot.give(FURNACE, 1).give(RAW, 1).give(COAL, 1);
        rig.start(Map.of("want", Map.of(IRON, 1)));
        rig.until(() -> bot.asked("furnace PEEK") > 0);
        var second = rig.body("second", 5, 5);
        second.give(RAW, 1).give(COAL, 1);
        rig.hub.join("g", second);
        rig.hub.leave("g", "bot");
        rig.bodies.remove("bot");
        assertEquals("done", rig.run(1500).stop());
        assertEquals(1, second.count(IRON));
    }
}
