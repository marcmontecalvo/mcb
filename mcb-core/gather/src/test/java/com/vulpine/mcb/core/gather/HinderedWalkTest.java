package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A walk that another body in the way, another job's cells or a motor out of time hindered says nothing against what
 * it went to: the task defers (it is asked again later) and writes off no spot, animal, drop, chest or furnace, and
 * counts no failure. A walk that got nowhere still ends the task as a failure.
 */
class HinderedWalkTest {
    private static final Cell FAR = new Cell(12, 64, 0);

    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));

    private SupplyLedger ledger() {
        return new SupplyLedger("g", rig.hub.claims(), rig.world, rig.pack.items(), new RecipeBook(),
            StationSpots.reach(() -> ReachFixtures.world(rig.world)));
    }

    /** Ticks the task to its end. */
    private Task.Status run(WorkTask task) {
        for (long tick = 1; tick < 400; tick++) {
            rig.tick();
            var status = task.tick(tick);
            if (status != Task.Status.RUNNING) return status;
        }
        return fail("never ended: " + bot.log);
    }

    private void deferred(WorkTask task, String reason) {
        assertEquals(Task.Status.FAILED, run(task));
        assertEquals(reason, task.reason());
        assertTrue(task.deferred(), "a hindered walk is asked again, not failed: " + task.reason());
    }

    private void failed(WorkTask task, String reason) {
        assertEquals(Task.Status.FAILED, run(task));
        assertEquals(reason, task.reason());
        assertFalse(task.deferred());
    }

    private <T extends GatherStep> T planned(Class<T> kind, String want, Map<String, Integer> held) {
        var plan = new GatherPlanner(rig.pack).plan(Map.of(want, 1), new Inventory(held, 36), GatherPlanner.Options.DEFAULT);
        return plan.steps().stream().filter(kind::isInstance).map(kind::cast).findFirst().orElseThrow();
    }

    // ---- tasks on their own ----

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void anExplorationWalkThatWasHinderedIsAskedAgain(String reason) {
        bot.hinderNext.add(reason);
        deferred(new Explore(ops, FAR, FAR, WalkRules.OPEN), reason);
        assertEquals(0, ops.failures.getOrDefault(reason, 0), "it is no failure of the body's");
    }

    @Test
    void anExplorationWalkThatGotNowhereStillFails() {
        bot.hinderNext.add("stuck");
        failed(new Explore(ops, FAR, FAR, WalkRules.OPEN), "stuck");
    }

    private Batch batch(FurnaceBook book) {
        var step = planned(GatherStep.Smelt.class, IRON, Map.of(RAW, 1, COAL, 1, FURNACE, 1));
        var batch = book.open(FAR, step, "bot", 1);
        batch.count = 1;
        batch.readyTick = 0;
        batch.busy = false;
        return batch;
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToACookedBatchThatWasHinderedIsAskedAgain(String reason) {
        var book = new FurnaceBook("g", rig.hub.claims(), rig.world, rig.pack);
        var batch = batch(book);
        bot.hinderNext.add(reason);
        deferred(new CollectFurnace(ops, batch, book, 200, WalkRules.OPEN), reason);
        assertFalse(batch.busy);
        assertEquals(List.of(batch), book.batches(), "the record stays");
    }

    @Test
    void aWalkToACookedBatchThatGotNowhereStillFails() {
        var book = new FurnaceBook("g", rig.hub.claims(), rig.world, rig.pack);
        bot.hinderNext.add("stuck");
        failed(new CollectFurnace(ops, batch(book), book, 200, WalkRules.OPEN), "stuck");
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToAFurnaceToLoadThatWasHinderedIsAskedAgain(String reason) {
        rig.put(12, 64, 0, FURNACE);
        rig.furnaces.put(FAR, new GatherRig.Furnace());
        var step = planned(GatherStep.Smelt.class, IRON, Map.of(RAW, 1, COAL, 1, FURNACE, 1));
        bot.give(RAW, 1).give(COAL, 1).hinderNext.add(reason);
        deferred(new LoadFurnace(ops, step, FAR, new FurnaceBook("g", rig.hub.claims(), rig.world, rig.pack), rig.pack,
            WalkRules.OPEN), reason);
    }

    private CraftItems craft(SupplyLedger supply) {
        var step = planned(GatherStep.Craft.class, "minecraft:wooden_axe",
            Map.of("minecraft:oak_planks", 3, "minecraft:stick", 2, TABLE, 1));
        return new CraftItems(ops, step, rig.pack, supply, WalkRules.OPEN, rig.drops());
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToATableToCraftAtThatWasHinderedIsAskedAgain(String reason) {
        bot.give("minecraft:oak_planks", 3).give("minecraft:stick", 2).hinderNext.add(reason);
        rig.put(12, 64, 0, TABLE);
        var supply = ledger();
        supply.noteStation(Recipe.Station.CRAFTING_TABLE, FAR);
        deferred(craft(supply), reason);
        assertEquals(0, bot.asked("craft"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToASpotForItsOwnTableThatWasHinderedIsAskedAgain(String reason) {
        bot.give("minecraft:oak_planks", 3).give("minecraft:stick", 2).give(TABLE, 1).hinderNext.add(reason);
        rig.put(12, 64, 0, TABLE);
        var supply = ledger();
        supply.noteStation(Recipe.Station.CRAFTING_TABLE, FAR);
        deferred(craft(supply), reason);
        assertEquals(0, bot.asked("place"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aStationWalkThatWasHinderedKeepsItsSpot(String reason) {
        bot.give(FURNACE, 1).hinderNext.add(reason);
        var task = GatherStation.shared(ops, ledger(), rig.pack, FURNACE, java.util.Optional::empty, WalkRules.OPEN);
        deferred(task, reason);
        assertNull(task.cell(), "no spot is written off: the next try asks the same spot first");
    }

    @Test
    void aStationWalkThatGotNowhereStillFails() {
        bot.give(FURNACE, 1).hinderNext.add("stuck");
        // the spot is written off and no other is free in a rig of one spot
        var task = GatherStation.shared(ops, ledger((c, f, taken) -> taken.isEmpty() ? java.util.Optional.of(FAR) : java.util.Optional.empty()),
            rig.pack, FURNACE, java.util.Optional::empty, WalkRules.OPEN);
        failed(task, "no_free_spot");
    }

    private SupplyLedger ledger(StationSpots spots) {
        return new SupplyLedger("g", rig.hub.claims(), rig.world, rig.pack.items(), new RecipeBook(), spots);
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToARoomySpotThatWasHinderedIsAskedAgain(String reason) {
        for (int x = -3; x <= 3; x++) for (int y = 64; y <= 67; y++) for (int z = -3; z <= 3; z++) rig.put(x, y, z, STONE);
        rig.put(0, 64, 0, "minecraft:air");
        rig.put(0, 65, 0, "minecraft:air");
        bot.give(COBBLE, 3).hinderNext.add(reason);
        var task = new ThrowAway(ops, () -> Map.of(COBBLE, 3), () -> ReachFixtures.world(rig.world), WalkRules.OPEN);
        deferred(task, reason);
        assertEquals(3, bot.count(COBBLE));
    }

    // ---- the stall rule ----

    /** Walks one op of 101 ticks to its end, as a motor that is held up does. */
    private void walkedFor101Ticks(long from) {
        ops.walk(from, com.vulpine.mcb.core.body.Goal.near(FAR, 4, 4), FAR, WalkRules.OPEN);
        assertNotNull(ops.poll(from + 101));
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void walksThatWereHinderedAreNoEvidenceOfBeingTrapped(String reason) {
        for (int i = 0; i < 8; i++) {
            bot.hinderNext.add(reason);
            walkedFor101Ticks(i * 101L);
        }
        assertNull(ops.stalled, "held up by others is not trapped");
        assertEquals(List.of(), ops.watch.stalls());
    }

    @Test
    void walksThatGotNowhereStillEndTheBodyStalled() {
        for (int i = 0; i < 4 && ops.stalled == null; i++) {
            bot.hinderNext.add("stuck");
            walkedFor101Ticks(i * 101L);
        }
        assertNotNull(ops.stalled);
    }

    // ---- a body hindered on every walk is not kept alive by that ----

    /** The reason the job's one worker was ended with, or null while it works on. */
    private String endedWith() {
        return rig.hub.events(0).stream().filter(e -> e.type().equals("job_worker_stalled"))
            .map(e -> String.valueOf(e.data().get("reason"))).findFirst().orElse(null);
    }

    /**
     * A body that is held up on every walk keeps asking, and a deferral is no headway: with nothing gained and nowhere
     * nearer in all that time, the stall rule ends it as it ends any body without useful work.
     */
    private void endsWithoutUsefulWork() {
        // Far past the stall window (100) and the longest the body may go without useful work (1200).
        rig.run(4000);
        assertNotNull(endedWith(), "still asking after 4000 ticks: " + bot.log.size() + " walks, " + rig.state());
        assertTrue(endedWith().startsWith("no_useful_work:"), endedWith());
        assertFalse(rig.running());
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aBodyHinderedOnEveryExplorationWalkIsEndedByTheStallRule(String reason) {
        bot.hinderAlways = reason;
        rig.start(Map.of("want", Map.of(LOG, 1), "explore_cap", 16));
        endsWithoutUsefulWork();
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aBodyHinderedOnEveryWalkToItsBlocksIsEndedByTheStallRule(String reason) {
        rig.put(12, 64, 0, LOG);
        bot.hinderAlways = reason;
        rig.start(Map.of("want", Map.of(LOG, 1), "explore_cap", 0));
        endsWithoutUsefulWork();
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aBodyHinderedOnEveryWalkToItsAnimalIsEndedByTheStallRule(String reason) {
        bot.hinderAlways = reason;
        rig.cow("a", 14, 0).start(Map.of("want", Map.of(BEEF, 1), "explore_cap", 0));
        endsWithoutUsefulWork();
    }

    /** The rule ends a body that gets nowhere, not one that was held up a while and then got through. */
    @Test
    void aBodyHeldUpForAWhileAndThenLetThroughStillGetsItsWork() {
        rig.put(12, 64, 0, LOG);
        bot.hinderAlways = "body_in_way";
        rig.start(Map.of("want", Map.of(LOG, 1), "explore_cap", 0));
        rig.run(1000);
        assertNull(endedWith(), "held up for less than the limit: " + rig.state());
        bot.hinderAlways = null;
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertEquals(1, bot.count(LOG));
    }

    // ---- a failure is counted once ----

    @Test
    void anExplorationWalkThatGotNowhereIsOneFailure() {
        bot.hinderNext.add("stuck");
        rig.start(Map.of("want", Map.of(LOG, 1), "explore_cap", 16)).run(60);
        assertEquals(1, rig.failed("bot").get("stuck"), rig.failed("bot") + " " + bot.log);
        assertTrue(rig.failed("bot").getOrDefault("no_source_in_view", 0) >= 1, "a failure no walk made is still counted: " + rig.failed("bot"));
    }

    // ---- jobs ----

    /** A place never looked at stays to be looked from: the next look goes to the same place. */
    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aHinderedWalkToAPlaceToLookFromLeavesThePlaceToBeTriedAgain(String reason) {
        bot.hinderNext.add(reason);
        rig.start(Map.of("want", Map.of(LOG, 1), "explore_cap", 16)).run(120);
        var walks = bot.log.stream().filter(l -> l.startsWith("goTo ")).toList();
        assertTrue(walks.size() >= 2, bot.log.toString());
        assertEquals(walks.get(0), walks.get(1), "the place it was kept from is the next one it goes to: " + walks);
        assertEquals(0, rig.failed("bot").getOrDefault(reason, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToAnAnimalThatWasHinderedIsAskedAgainNotTheAnimalWrittenOff(String reason) {
        bot.hinderNext.add(reason);
        rig.cow("a", 14, 0).start(Map.of("want", Map.of(BEEF, 1), "explore_cap", 0));
        assertEquals("done", rig.run(3000).stop(), rig.missing() + " " + bot.log);
        assertEquals(1, rig.metrics("bot").get("killed"));
        assertEquals(1, bot.asked("fight a"), bot.log.toString());
        assertEquals(Map.of(), rig.failed("bot"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void walksToADropThatWereHinderedAreNotCountedAgainstIt(String reason) {
        bot.chase = 14;
        rig.world.set(new Cell(20, 63, 0), STONE);
        rig.cow("a", 4, 0).start(Map.of("want", Map.of(BEEF, 1), "explore_cap", 0));
        rig.until(() -> !rig.drops.isEmpty());
        bot.hinderNext.add(reason);
        bot.hinderNext.add(reason);
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertTrue(bot.hinderNext.isEmpty(), "the walks to the drop were hindered: " + bot.log);
        assertEquals(2, bot.count(BEEF));
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToBlocksThatWasHinderedIsAskedAgainAndIsNoFailure(String reason) {
        rig.put(12, 64, 0, LOG);
        bot.hinderNext.add(reason);
        rig.start(Map.of("want", Map.of(LOG, 1), "explore_cap", 0));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertEquals(1, bot.count(LOG));
        assertEquals(Map.of(), rig.failed("bot"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToASpotForAStationThatWasHinderedIsAskedAgainOnTheSameSpot(String reason) {
        bot.give(TABLE, 1).give("minecraft:oak_planks", 8).give("minecraft:stick", 2);
        Cell feet = new Cell(0, 64, 0);
        Cell spot = StationSpots.reach(() -> ReachFixtures.world(rig.world)).near(feet, feet, Set.of()).orElseThrow();
        bot.hindered.put(spot, reason);
        rig.start(Map.of("want", Map.of("minecraft:wooden_axe", 1)));
        assertEquals("done", rig.run(3000).stop(), String.valueOf(rig.missing()));
        assertEquals(1, bot.asked("place " + TABLE + " " + spot.text()), bot.log.toString());
        assertEquals(Map.of(), rig.failed("bot"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkToASpotForATransformThatWasHinderedIsAskedAgainOnTheSameSpot(String reason) {
        bot.give("minecraft:stone_axe", 1).give(LOG, 1);
        Cell feet = new Cell(0, 64, 0);
        Cell spot = StationSpots.reach(() -> ReachFixtures.world(rig.world)).near(feet, feet, Set.of()).orElseThrow();
        bot.hindered.put(spot, reason);
        rig.start(Map.of("want", Map.of("minecraft:stripped_oak_log", 1)));
        assertEquals("done", rig.run(600).stop(), String.valueOf(rig.missing()));
        assertEquals(1, bot.asked("place " + LOG + " " + spot.text()), bot.log.toString());
        assertEquals(Map.of(), rig.failed("bot"));
    }

    /** The job neither fails the delivery nor writes the chest off, and counts no failure: it walks to the same chest again. */
    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aDeliveryWalkThatWasHinderedIsAskedAgainAtTheSameChest(String reason) {
        Cell chest = new Cell(3, 64, 0);
        bot.give(LOG, 1);
        bot.hindered.put(chest, reason);
        rig.chest(3, 64, 0, Map.of()).start(Map.of("want", Map.of(LOG, 1), "deliver", Map.of("container", List.of(3, 64, 0))));
        assertEquals("done", rig.run(1300).stop(), String.valueOf(rig.missing()));
        assertEquals(1, rig.chests.get(chest).get(LOG));
        assertEquals(2, bot.asked("goTo " + chest.text()), bot.log.toString());
        assertEquals(Map.of(), rig.failed("bot"), "a hindrance is no failure");
    }
}
