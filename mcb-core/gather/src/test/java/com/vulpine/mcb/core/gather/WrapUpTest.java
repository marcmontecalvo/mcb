package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import java.util.Map;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** The wrap-up signal: each task stops at its first clean point, or finishes where finishing is the clean point. */
class WrapUpTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));
    private final Cell far = new Cell(12, 64, 0);

    @Test
    void aCancelledWalkCountsItsTicksOnce() {
        ops.walk(1, Goal.near(far, 1), far, WalkRules.OPEN);
        assertNull(ops.poll(5));
        ops.cancel();
        assertEquals(4, ops.walkTicks);
        assertFalse(ops.active());
        ops.cancel();
        assertEquals(4, ops.walkTicks);
    }

    @Test
    void aStoppedWalkCountsItsTicksOnce() {
        ops.walk(1, Goal.near(far, 1), far, WalkRules.OPEN);
        ops.stop(7);
        assertEquals(6, ops.walkTicks);
    }

    @Test
    void aWalkThatEndedIsNotCountedAgainByCancel() {
        ops.walk(1, Goal.near(far, 1), far, WalkRules.OPEN);
        for (int t = 2; t < 400 && ops.poll(t) == null; t++) rig.tick();
        long counted = ops.walkTicks;
        assertTrue(counted > 0);
        ops.cancel();
        assertEquals(counted, ops.walkTicks);
    }

    @Test
    void aStopWithNoActionCountsNothing() {
        ops.stop(9);
        assertEquals(0, ops.walkTicks);
        assertEquals(0, ops.actTicks);
        assertEquals(0, ops.idleTicks);
    }

    @Test
    void aStopAfterTheActionSettledDoesNotCountItAgain() {
        ops.walk(1, Goal.near(far, 1), far, WalkRules.OPEN);
        for (int t = 2; t < 400 && ops.poll(t) == null; t++) rig.tick();
        long walked = ops.walkTicks;
        assertTrue(walked > 0);
        ops.stop(walked + 50);
        assertEquals(walked, ops.walkTicks, "the ticks since it ended were spent with no action: they are no walk's");
        assertEquals(0, ops.actTicks);
    }

    @Test
    void aStopCountsAnActionToTheTickItIsStoppedAtNotTheLastPoll() {
        ops.walk(1, Goal.near(far, 1), far, WalkRules.OPEN);
        assertNull(ops.poll(3));
        ops.stop(8);
        assertEquals(7, ops.walkTicks);
        ops.stop(20);
        assertEquals(7, ops.walkTicks);
    }

    @Test
    void aCancelledActCountsAsActNotWalk() {
        ops.start(2, "mine", far, () -> bot.goTo(Goal.near(far, 1), WalkRules.OPEN));
        assertNull(ops.poll(6));
        ops.cancel();
        assertEquals(4, ops.actTicks);
        assertEquals(0, ops.walkTicks);
    }

    private static void tickTo(WorkTask task, GatherRig rig, long from, int ticks) {
        for (int i = 0; i < ticks; i++) {
            rig.tick();
            task.tick(from + i);
        }
    }

    private SupplyLedger ledger() {
        var recipes = new RecipeBook();
        return new SupplyLedger("g", rig.hub.claims(), rig.world, rig.pack.items(), recipes,
            StationSpots.reach(() -> ReachFixtures.world(rig.world)));
    }

    @Test
    void aDeliveryOnItsWayStopsAndKeepsWhatItHolds() {
        var chest = new Cell(12, 64, 0);
        rig.chest(12, 64, 0, Map.of());
        bot.give(COBBLE, 5);
        var task = new Delivery(ops, ledger(), Delivery.Why.DELIVER, chest, () -> Map.of(COBBLE, 5), WalkRules.OPEN);
        tickTo(task, rig, 1, 5);
        assertEquals(Task.Status.RUNNING, task.tick(6));
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(7));
        assertTrue(task.stoppedShort());
        assertFalse(ops.active());
        assertTrue(ops.walkTicks > 0);
        assertEquals(5, bot.count(COBBLE));
        assertEquals(0, bot.asked("container"));
    }

    @Test
    void aDeliveryAtTheChestFinishesIt() {
        var chest = new Cell(2, 64, 0);
        rig.chest(2, 64, 0, Map.of());
        bot.give(COBBLE, 5);
        var task = new Delivery(ops, ledger(), Delivery.Why.DELIVER, chest, () -> Map.of(COBBLE, 5), WalkRules.OPEN);
        long tick = 1;
        while (!task.arrived() && tick < 200) tickTo(task, rig, tick++, 1);
        assertTrue(task.arrived());
        task.wrapUp();
        for (; tick < 300 && task.tick(tick) == Task.Status.RUNNING; tick++) rig.tick();
        assertEquals(Task.Status.DONE, task.tick(tick));
        assertFalse(task.stoppedShort());
        assertEquals(0, bot.count(COBBLE));
        assertEquals(5, rig.chests.get(chest).get(COBBLE));
    }

    private ThrowAway thrower() {
        bot.give(COBBLE, 3);
        return new ThrowAway(ops, () -> Map.of(COBBLE, 3), () -> ReachFixtures.world(rig.world), WalkRules.OPEN);
    }

    @Test
    void aThrowThatHasNotBegunStops() {
        var task = thrower();
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(1));
        assertTrue(task.stoppedShort());
        assertEquals(3, bot.count(COBBLE));
        assertEquals(0, bot.asked("drop"));
    }

    @Test
    void aThrowUnderWayIsFinished() {
        var task = thrower();
        long tick = 1;
        while (bot.asked("drop") == 0 && tick < 100) tickTo(task, rig, tick++, 1);
        assertEquals(1, bot.asked("drop"));
        task.wrapUp();
        for (; tick < 200 && task.tick(tick) == Task.Status.RUNNING; tick++) rig.tick();
        assertEquals(Task.Status.DONE, task.tick(tick));
        assertFalse(task.stoppedShort());
        assertEquals(0, bot.count(COBBLE));
    }

    @Test
    void sparedDropsAreLeftToTheOthersButAWantedFetchIsNot() {
        rig.drops.add(new com.vulpine.mcb.core.world.Drop("d", COBBLE, 1, 12.5, 64, 0.5, true));
        var spare = CollectDrops.from(ops, rig.drops(), java.util.List.of(COBBLE), far, 1, false, WalkRules.OPEN).spare();
        spare.wrapUp();
        assertEquals(Task.Status.DONE, spare.tick(2));
        assertTrue(spare.stoppedShort());
        var wanted = CollectDrops.from(ops, rig.drops(), java.util.List.of(COBBLE), far, 1, false, WalkRules.OPEN);
        wanted.wrapUp();
        assertEquals(Task.Status.RUNNING, wanted.tick(2));
        assertFalse(wanted.stoppedShort());
    }

    private <T extends GatherStep> T planned(Class<T> kind, String want, Map<String, Integer> held) {
        var plan = new GatherPlanner(rig.pack).plan(Map.of(want, 1), new Inventory(held, 36), GatherPlanner.Options.DEFAULT);
        return plan.steps().stream().filter(kind::isInstance).map(kind::cast).findFirst().orElseThrow();
    }

    /** Ticks the task until the body was asked for something starting with {@code asked}; the next tick to run. */
    private long tickUntilAsked(WorkTask task, String asked) {
        long tick = 1;
        while (bot.asked(asked) == 0 && tick < 300) tickTo(task, rig, tick++, 1);
        assertEquals(1, bot.asked(asked));
        return tick;
    }

    private void finishOff(WorkTask task, long tick) {
        for (; tick < 600 && task.tick(tick) == Task.Status.RUNNING; tick++) rig.tick();
        assertEquals(Task.Status.DONE, task.tick(tick));
    }

    private JobContext context() {
        return new JobContext() {
            @Override public String dimension() { return rig.dimension(); }
            @Override public WorldView world() { return rig.world; }
            @Override public EntityView entities() { return rig.entities(); }
            @Override public DropView drops() { return rig.drops(); }
            @Override public WorldScan scan() { return rig.scan(); }
            @Override public void watch(Box box, WorldChanges changes) { }
            @Override public JobHub hub() { return rig.hub; }
        };
    }

    private FurnaceBook book() { return new FurnaceBook("g", rig.hub.claims(), rig.world, rig.pack); }

    private GatherStep.Smelt smelt() {
        return planned(GatherStep.Smelt.class, IRON, Map.of(RAW, 1, COAL, 1, FURNACE, 1));
    }

    private Batch cooked(FurnaceBook book, Cell at) {
        var batch = book.open(at, smelt(), "bot", 1);
        batch.count = 1;
        batch.readyTick = 0;
        batch.busy = false;
        return batch;
    }

    private Cell furnaceAt(int x) {
        var cell = new Cell(x, 64, 0);
        rig.put(x, 64, 0, FURNACE);
        var furnace = new GatherRig.Furnace();
        furnace.input = RAW;
        furnace.inputs = 1;
        furnace.fuel = COAL;
        furnace.fuels = 1;
        furnace.started = -400;
        rig.furnaces.put(cell, furnace);
        return cell;
    }

    @Test
    void aBatchOnItsWayToIsLeftForLaterAndItsRecordKept() {
        var book = book();
        var batch = cooked(book, far);
        var task = new CollectFurnace(ops, batch, book, 200, WalkRules.OPEN);
        tickTo(task, rig, 1, 5);
        assertEquals(Task.Status.RUNNING, task.tick(6));
        assertTrue(batch.busy);
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(7));
        assertTrue(task.stoppedShort());
        assertFalse(ops.active());
        assertTrue(ops.walkTicks > 0);
        assertFalse(batch.busy);
        assertEquals(java.util.List.of(batch), book.batches());
        assertEquals(0, bot.asked("furnace"));
    }

    @Test
    void aBatchBeingTakenOutIsTakenOut() {
        var book = book();
        var batch = cooked(book, furnaceAt(2));
        var task = new CollectFurnace(ops, batch, book, 200, WalkRules.OPEN);
        long tick = tickUntilAsked(task, "furnace TAKE");
        task.wrapUp();
        finishOff(task, tick);
        assertFalse(task.stoppedShort());
        assertEquals(1, bot.count(IRON));
        assertEquals(1, ops.smelted);
        assertTrue(book.batches().isEmpty());
    }

    @Test
    void aLoadOnItsWayGivesTheFurnaceBack() {
        bot.give(RAW, 1).give(COAL, 1);
        var book = book();
        var task = new LoadFurnace(ops, smelt(), far, book, rig.pack, WalkRules.OPEN);
        tickTo(task, rig, 1, 5);
        assertEquals(1, book.batches().size());
        assertTrue(rig.hub.claims().heldByOther(ClaimKey.zone("furnace:" + far.text()), "other", rig.now));
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(6));
        assertTrue(task.stoppedShort());
        assertFalse(ops.active());
        assertTrue(book.batches().isEmpty());
        assertFalse(rig.hub.claims().heldByOther(ClaimKey.zone("furnace:" + far.text()), "other", rig.now));
        assertEquals(1, bot.count(RAW));
        assertEquals(1, bot.count(COAL));
        assertEquals(0, bot.asked("furnace FUEL") + bot.asked("furnace LOAD"));
    }

    @Test
    void aLoadAlreadyBeingFueledIsFinishedAndBooked() {
        bot.give(RAW, 1).give(COAL, 1);
        var cell = new Cell(2, 64, 0);
        rig.put(2, 64, 0, FURNACE);
        rig.furnaces.put(cell, new GatherRig.Furnace());
        var book = book();
        var task = new LoadFurnace(ops, smelt(), cell, book, rig.pack, WalkRules.OPEN);
        long tick = tickUntilAsked(task, "furnace FUEL");
        task.wrapUp();
        finishOff(task, tick);
        assertFalse(task.stoppedShort());
        assertEquals(1, bot.asked("furnace LOAD"));
        assertEquals(1, rig.furnaces.get(cell).inputs);
        assertEquals(1, book.batches().size());
        assertTrue(book.batches().getFirst().cooking());
        assertFalse(book.batches().getFirst().busy);
    }

    private GatherStep.Craft axe() {
        return planned(GatherStep.Craft.class, "minecraft:wooden_axe", Map.of("minecraft:oak_planks", 3, "minecraft:stick", 2, TABLE, 1));
    }

    private CraftItems craft(SupplyLedger supply) {
        return new CraftItems(ops, axe(), rig.pack, supply, WalkRules.OPEN, rig.drops());
    }

    @Test
    void aCraftOnItsWayToATableStops() {
        bot.give("minecraft:oak_planks", 3).give("minecraft:stick", 2);
        rig.put(12, 64, 0, TABLE);
        var supply = ledger();
        supply.noteStation(com.vulpine.mcb.core.item.Recipe.Station.CRAFTING_TABLE, far);
        var task = craft(supply);
        tickTo(task, rig, 1, 5);
        assertEquals(Task.Status.RUNNING, task.tick(6), task.reason());
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(7));
        assertTrue(task.stoppedShort());
        assertFalse(ops.active());
        assertTrue(ops.walkTicks > 0);
        assertEquals(3, bot.count("minecraft:oak_planks"));
        assertEquals(0, bot.asked("craft"));
    }

    @Test
    void aCraftAtAFarTableOnItsWayToPlaceItsOwnStops() {
        bot.give("minecraft:oak_planks", 3).give("minecraft:stick", 2).give(TABLE, 1);
        rig.put(12, 64, 0, TABLE);
        var supply = ledger();
        supply.noteStation(com.vulpine.mcb.core.item.Recipe.Station.CRAFTING_TABLE, far);
        var task = craft(supply);
        assertEquals(Task.Status.RUNNING, task.tick(1), task.reason());
        assertTrue(ops.active());
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(2), task.reason());
        assertTrue(task.stoppedShort());
        assertFalse(ops.active());
        assertEquals(1, bot.count(TABLE));
        assertEquals(0, bot.asked("place"));
        assertEquals(0, bot.asked("craft"));
    }

    @Test
    void aCraftUnderWayIsMadeAndItsOwnTableTakenUp() {
        bot.give("minecraft:oak_planks", 3).give("minecraft:stick", 2).give(TABLE, 1);
        var task = craft(ledger());
        long tick = tickUntilAsked(task, "craft");
        task.wrapUp();
        finishOff(task, tick);
        assertFalse(task.stoppedShort());
        assertEquals(1, bot.count("minecraft:wooden_axe"));
        assertEquals(1, bot.asked("break"));
        assertEquals(1, bot.count(TABLE));
        assertEquals(0, rig.placed(TABLE));
    }

    /** A table is cut fastest with an axe; one the plan spares is not what takes the table up again. */
    @Test
    void aSparedAxeIsNotWhatTakesTheCraftingTableUpAgain() {
        bot.give("minecraft:oak_planks", 3).give("minecraft:stick", 2).give(TABLE, 1).give("minecraft:stone_axe", 1);
        ops.spared = java.util.Set.of("minecraft:stone_axe");
        var task = craft(ledger());
        long tick = tickUntilAsked(task, "craft");
        task.wrapUp();
        finishOff(task, tick);
        // the axe it has just made is the other one it holds
        assertEquals(java.util.List.of("minecraft:wooden_axe"), bot.brokeWith);
        assertEquals(1, bot.count(TABLE));
    }

    /** An axe whose last uses are for work that waits for its replacement is not worn on a table either. */
    @Test
    void anAxeBeingReplacedIsNotWhatTakesTheCraftingTableUpAgain() {
        bot.give("minecraft:oak_planks", 3).give("minecraft:stick", 2).give(TABLE, 1).give("minecraft:stone_axe", 1);
        ops.replaced = java.util.Set.of("minecraft:stone_axe", "minecraft:wooden_axe");
        var task = craft(ledger());
        finishOff(task, tickUntilAsked(task, "craft"));
        assertEquals(java.util.List.of(com.vulpine.mcb.core.body.Body.BARE_HAND), bot.brokeWith);
    }

    @Test
    void theCraftingTableIsTakenUpByHandWhileEveryAxeHeldIsSpared() {
        bot.give("minecraft:oak_planks", 3).give("minecraft:stick", 2).give(TABLE, 1).give("minecraft:stone_axe", 1);
        ops.spared = java.util.Set.of("minecraft:stone_axe", "minecraft:wooden_axe");
        var task = craft(ledger());
        long tick = tickUntilAsked(task, "craft");
        task.wrapUp();
        finishOff(task, tick);
        assertEquals(java.util.List.of(com.vulpine.mcb.core.body.Body.BARE_HAND), bot.brokeWith);
        assertEquals(1, bot.count(TABLE));
    }

    @Test
    void aTransformOnItsWayStopsAndFreesItsSpot() {
        bot.give("minecraft:stone_axe", 1).give(LOG, 1);
        var step = planned(GatherStep.Transform.class, "minecraft:stripped_oak_log", Map.of("minecraft:stone_axe", 1, LOG, 1));
        var task = new TransformBlocks(ops, step, context(), ledger(), new ToolPolicy(rig.pack), WalkRules.OPEN);
        task.tick(1);
        assertTrue(ops.active());
        assertFalse(rig.hub.claims().keysOf("bot", rig.now).isEmpty());
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(2));
        assertTrue(task.stoppedShort());
        assertFalse(ops.active());
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).isEmpty());
        assertEquals(1, bot.count(LOG));
        assertEquals(0, bot.asked("place"));
    }

    /** The best axe held is what a body takes by itself; the plan's lowest one breaks the block as it changed it. */
    @Test
    void aTransformedBlockIsBrokenWithTheLowestToolNotTheBest() {
        bot.give("minecraft:stone_axe", 1).give("minecraft:diamond_axe", 1).give(LOG, 1);
        assertEquals(java.util.List.of("minecraft:stone_axe"), transformed());
    }

    @Test
    void aTransformedBlockIsBrokenByHandRatherThanWithAnAxeThatIsBeingReplaced() {
        bot.give("minecraft:stone_axe", 1).give(LOG, 1);
        ops.replaced = java.util.Set.of("minecraft:stone_axe");
        assertEquals(java.util.List.of(com.vulpine.mcb.core.body.Body.BARE_HAND), transformed());
    }

    @Test
    void anAxeTheStepMayNotWearNeitherChangesTheBlockNorBreaksIt() {
        bot.give("minecraft:stone_axe", 1).give("minecraft:diamond_axe", 1).give(LOG, 1);
        ops.spared = java.util.Set.of("minecraft:stone_axe");
        assertEquals(java.util.List.of("minecraft:diamond_axe"), transformed());
        assertEquals(java.util.List.of("minecraft:diamond_axe"), bot.usedWith);
    }

    /** What the block was broken with, once the log is stripped and brought in. */
    private java.util.List<String> transformed() {
        var step = planned(GatherStep.Transform.class, "minecraft:stripped_oak_log", Map.of("minecraft:stone_axe", 1, LOG, 1));
        var task = new TransformBlocks(ops, step, context(), ledger(), new ToolPolicy(rig.pack), WalkRules.OPEN);
        finishOff(task, tickUntilAsked(task, "place " + LOG));
        return bot.brokeWith;
    }

    @Test
    void aTransformUnderWayIsUsedBrokenAndCollected() {
        bot.give("minecraft:stone_axe", 1).give(LOG, 1);
        var step = planned(GatherStep.Transform.class, "minecraft:stripped_oak_log", Map.of("minecraft:stone_axe", 1, LOG, 1));
        var task = new TransformBlocks(ops, step, context(), ledger(), new ToolPolicy(rig.pack), WalkRules.OPEN);
        long tick = tickUntilAsked(task, "place " + LOG);
        task.wrapUp();
        finishOff(task, tick);
        assertFalse(task.stoppedShort());
        assertEquals(1, bot.asked("use"));
        assertEquals(1, bot.asked("break"));
        assertEquals(0, rig.placed(LOG));
        assertEquals(0, rig.placed("minecraft:stripped_oak_log"));
    }

    @Test
    void aStationOnItsWayToItsSpotStops() {
        bot.give(FURNACE, 1);
        var task = GatherStation.shared(ops, ledger(), rig.pack, FURNACE, java.util.Optional::empty, WalkRules.OPEN);
        task.tick(1);
        assertTrue(ops.active());
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(2));
        assertTrue(task.stoppedShort());
        assertFalse(ops.active());
        assertEquals(1, bot.count(FURNACE));
        assertEquals(0, bot.asked("place"));
    }

    @Test
    void aStationBeingPlacedIsPlaced() {
        bot.give(FURNACE, 1);
        var task = GatherStation.shared(ops, ledger(), rig.pack, FURNACE, java.util.Optional::empty, WalkRules.OPEN);
        long tick = tickUntilAsked(task, "place " + FURNACE);
        task.wrapUp();
        finishOff(task, tick);
        assertFalse(task.stoppedShort());
        assertEquals(0, bot.count(FURNACE));
        assertEquals(1, rig.placed(FURNACE));
        assertNotNull(task.cell());
    }

    @Test
    void aHuntThatIsOnItsWayStopsWhenTheNeedIsMet() {
        rig.cow("a", 14, 0).start(Map.of("want", Map.of(BEEF, 1), "explore_cap", 0));
        rig.until(() -> bot.asked("goTo") > 0);
        rig.run(3);
        bot.give(BEEF, 1);
        assertEquals("done", rig.run(100).stop());
        assertEquals(0, bot.asked("fight"));
        assertEquals(0, rig.metrics("bot").get("killed"));
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).isEmpty());
    }
}
