package com.vulpine.mcb.core.supply;

import static com.vulpine.mcb.core.supply.Rig.NEAR;
import static com.vulpine.mcb.core.supply.Rig.map;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.COAL;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.COBBLE;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.F1;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.F2;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.FURNACE;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.INGOT;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.RAW_IRON;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.TABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.crew.CrewFurnaces;
import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.item.RecipeTable;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.supply.SmeltPlan.Order;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Fetch the input and fuel, get a furnace, load it and walk away: the batch cooks while the build goes on. */
class StartSmeltTest {
    static final Cell SPOT = new Cell(12, 64, 4);
    static final Cell SPOT2 = new Cell(12, 64, 6);
    private static final String RAW_GOLD = "minecraft:raw_gold";

    private Rig rig;
    private Seen a;
    private Ticker clock;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        a = rig.body("a");
        clock = rig.ticker();
    }

    private Order plan(Map<String, Integer> unbuilt) {
        return SmeltPlan.plan(rig.ledger, "a", unbuilt, clock.tick()).orElseThrow();
    }

    private StartSmelt start(Map<String, Integer> unbuilt) {
        return new StartSmelt(rig.ledger, a, plan(unbuilt));
    }

    private FurnaceState furnace(Cell c) {
        return rig.world.furnace(c).orElseThrow().state();
    }

    private Optional<String> holder(Cell c) {
        return rig.claims.owner(CrewFurnaces.key(c), clock.tick());
    }

    /** Lets the world run until {@code tick}. */
    static void until(Ticker clock, long tick) {
        while (clock.tick() <= tick) clock.once(t -> { });
    }

    @Test
    void loadsAFreeFurnaceAndEndsWithoutWaitingForIt() {
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2);

        assertEquals(Status.DONE, clock.run(start(map(INGOT, 11))));

        FurnaceState state = furnace(F1);
        assertEquals(RAW_IRON, state.input().item());
        assertEquals(11, state.input().count());
        assertTrue(state.lit());
        assertEquals(0, a.count(RAW_IRON));
        Batch b = rig.ledger.furnaces().batch(F1).orElseThrow();
        assertFalse(b.busy);
        assertEquals(11, b.count);
        assertEquals("a", b.keeper);
        assertEquals("job", b.owner());
        assertTrue(b.readyTick > clock.tick() + 2100 && b.readyTick <= clock.tick() + 2200, "11 x 200 ticks");
        assertEquals(Optional.of("job"), holder(F1));
        assertEquals(map(INGOT, 11), rig.ledger.furnaces().pendingOutput());
        assertTrue(a.calls("goTo").stream().anyMatch(c -> c.args().get(0).equals(Goal.reachToUse(F1))));

        until(clock, b.readyTick + 1);
        assertEquals(11, furnace(F1).output().count());
    }

    @Test
    void twentyTwoRawIronGoElevenIntoEachOfTwoFurnaces() {
        rig.furnaces(F1, F2);
        rig.known(NEAR, RAW_IRON, 22, COAL, 4);

        assertEquals(Status.DONE, clock.run(start(map(INGOT, 22))));

        assertEquals(11, furnace(F1).input().count());
        assertEquals(11, furnace(F2).input().count());
        assertEquals(2, rig.ledger.furnaces().batches().size());
        assertEquals(map(INGOT, 22), rig.ledger.furnaces().pendingOutput());
    }

    @Test
    void aFurnaceFromStockIsPlacedAtAFreeSpot() {
        rig.spotsAt(SPOT);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, FURNACE, 1);

        assertEquals(Status.DONE, clock.run(start(map(INGOT, 11))));

        assertEquals(FURNACE, BlockState.name(rig.world.state(SPOT)));
        assertTrue(rig.ledger.furnaces().cells().contains(SPOT));
        assertTrue(rig.claims.owner(ClaimKey.station(SPOT), clock.tick()).isEmpty(), "the spot's claim went with the placing");
        assertEquals(11, rig.ledger.furnaces().batch(SPOT).orElseThrow().count);
        assertEquals(0, a.count(FURNACE));
    }

    @Test
    void aFurnaceIsCraftedFromEightCobblestoneAtTheTable() {
        rig.world.set(TABLE, "minecraft:crafting_table");
        rig.ledger.noteStation(Station.CRAFTING_TABLE, TABLE);
        rig.spotsAt(SPOT);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, COBBLE, 8);

        assertEquals(Status.DONE, clock.run(start(map(INGOT, 11))));

        assertTrue(a.calls("craft").stream().anyMatch(c -> c.args().get(0).equals("minecraft:furnace")));
        assertEquals(FURNACE, BlockState.name(rig.world.state(SPOT)));
        assertEquals(11, furnace(SPOT).input().count());
    }

    /** Logs burnt over logs give charcoal: what goes in and what burns are one item, and the furnace is still made. */
    @Test
    void aFurnaceIsCraftedForLogsThatCookOverTheSameLogs() {
        rig.world.set(TABLE, "minecraft:crafting_table");
        rig.ledger.noteStation(Station.CRAFTING_TABLE, TABLE);
        rig.spotsAt(SPOT);
        rig.known(NEAR, SmeltPlanTest.LOG, 24, COBBLE, 8);
        Order order = plan(map(SmeltPlanTest.CHARCOAL, 3));
        assertEquals(order.ingredient(), order.fuel(), String.valueOf(order));

        assertEquals(Status.DONE, clock.run(new StartSmelt(rig.ledger, a, order)));

        assertEquals(FURNACE, BlockState.name(rig.world.state(SPOT)));
        assertEquals(SmeltPlanTest.LOG, furnace(SPOT).input().item());
    }

    /** The job's own furnace sits in the chest: the smelter is crafted from cobblestone, the house's is left. */
    @Test
    void aFurnaceTheJobPlacesIsNeverTakenForTheSmelter() {
        rig.world.set(TABLE, "minecraft:crafting_table");
        rig.ledger.noteStation(Station.CRAFTING_TABLE, TABLE);
        rig.spotsAt(SPOT);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, COBBLE, 8, FURNACE, 1);
        rig.ledger.setNeed(map(FURNACE, 1));

        assertEquals(Status.DONE, clock.run(start(map(INGOT, 11))));

        assertTrue(a.calls("craft").stream().anyMatch(c -> c.args().get(0).equals("minecraft:furnace")));
        assertEquals(1, rig.count(NEAR, FURNACE), "the house's furnace stays in the chest");
        assertEquals(FURNACE, BlockState.name(rig.world.state(SPOT)));
        assertEquals(11, furnace(SPOT).input().count());
    }

    @Test
    void aSpareFurnaceInTheChestIsTakenInsteadOfCraftingOne() {
        rig.spotsAt(SPOT);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, FURNACE, 2);
        rig.ledger.setNeed(map(FURNACE, 1));

        assertEquals(Status.DONE, clock.run(start(map(INGOT, 11))));

        assertTrue(a.calls("craft").isEmpty());
        assertEquals(1, rig.count(NEAR, FURNACE), "one spare taken, the house's left");
        assertEquals(FURNACE, BlockState.name(rig.world.state(SPOT)));
    }

    @Test
    void aFurnaceMadeAtTheTableFromACrewmatesCobblestoneShareNeedsNoChestStock() {
        Seen b = rig.body("b").give(COBBLE, 8);
        rig.world.set(TABLE, "minecraft:crafting_table");
        rig.ledger.noteStation(Station.CRAFTING_TABLE, TABLE);
        rig.spotsAt(SPOT);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, COBBLE, 8);
        rig.ledger.setNeed(map(COBBLE, 8));

        assertEquals(Status.DONE, clock.run(new StartSmelt(
            rig.ledger, b, SmeltPlan.plan(rig.ledger, "b", map(INGOT, 11), clock.tick()).orElseThrow())));

        assertEquals(FURNACE, BlockState.name(rig.world.state(SPOT)));
        assertEquals(8, rig.count(NEAR, COBBLE));
    }

    @Test
    void noFurnaceAtAllFailsAsNoFurnace() {
        rig.known(NEAR, RAW_IRON, 8, COAL, 1);
        Order order = new Order(RecipeTable.vanilla().get("minecraft:iron_ingot_from_smelting_raw_iron"), RAW_IRON,
            COAL, java.util.List.of(new SmeltPlan.Load(8, 1)), 1);
        StartSmelt task = new StartSmelt(rig.ledger, a, order);

        assertEquals(Status.FAILED, clock.run(task));

        assertEquals(StartSmelt.NO_FURNACE, task.reason());
    }

    @Test
    void aFurnaceThatCannotBePlacedBecauseTheTableHasNoSpotSaysSo() {
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, COBBLE, 8, "minecraft:oak_planks", 4);
        StartSmelt task = start(map(INGOT, 11));

        assertEquals(Status.FAILED, clock.run(task));

        assertEquals(Crafting.NO_SPOT, task.reason());
    }

    @Test
    void cancelledWhileCraftingTheFurnaceLeavesNothingBehind() {
        rig.world.set(TABLE, "minecraft:crafting_table");
        rig.ledger.noteStation(Station.CRAFTING_TABLE, TABLE);
        rig.spotsAt(SPOT);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, COBBLE, 8);
        StartSmelt task = start(map(INGOT, 11));
        clock.once(t -> { }, task);

        task.cancel();

        assertEquals(Status.FAILED, task.tick(clock.tick()));
        assertEquals("cancelled", task.reason());
        assertTrue(rig.ledger.furnaces().batches().isEmpty());
        assertTrue(rig.ledger.reservations(clock.tick()).isEmpty());
    }

    @Test
    void aSpotThatCannotTakeTheFurnaceIsLeftForTheNext() {
        rig.world.set(SPOT, "minecraft:stone");
        rig.spotsAt(SPOT, SPOT2);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, FURNACE, 1);

        assertEquals(Status.DONE, clock.run(start(map(INGOT, 11))));

        assertEquals(FURNACE, BlockState.name(rig.world.state(SPOT2)));
        assertTrue(rig.claims.owner(ClaimKey.station(SPOT), clock.tick()).isEmpty());
    }

    @Test
    void noSpotForTheFurnaceFails() {
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, FURNACE, 1);
        StartSmelt task = start(map(INGOT, 11));

        assertEquals(Status.FAILED, clock.run(task));

        assertEquals(Crafting.NO_SPOT, task.reason());
        assertTrue(rig.ledger.furnaces().batches().isEmpty());
    }

    @Test
    void aFurnaceHoldingSomeoneElsesWorkIsLeftAloneAndTheStartFails() {
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2);
        StartSmelt task = start(map(INGOT, 11));
        Seen other = rig.body("o", new Cell(4, 64, 4)).give(RAW_GOLD, 3);
        assertTrue(other.furnace(F1, FurnaceOrder.load(RAW_GOLD, 3)).status() != null);

        assertEquals(Status.FAILED, clock.run(task));

        assertEquals("furnace_occupied", task.reason());
        assertTrue(rig.ledger.furnaces().batch(F1).isEmpty());
        assertTrue(holder(F1).isEmpty());
        assertTrue(rig.ledger.furnaces().free(F1, clock.tick()).isEmpty(), "left alone for a while");
        assertEquals(RAW_GOLD, furnace(F1).input().item());
    }

    /** Someone's stick in the fuel slot: coal cannot go in with it, and it alone cooks nothing. */
    private void leaveAStickIn(Cell furnace) {
        Seen other = rig.body("o", new Cell(4, 64, 4)).give("minecraft:stick", 1);
        other.furnace(furnace, FurnaceOrder.fuel("minecraft:stick", 1));
    }

    @Test
    void aFurnaceWithForeignFuelIsLeftForAnotherOne() {
        rig.furnaces(F1, F2);
        rig.known(NEAR, RAW_IRON, 8, COAL, 2);
        StartSmelt task = start(map(INGOT, 8));
        leaveAStickIn(F1);

        assertEquals(Status.DONE, clock.run(task));

        assertEquals(8, furnace(F2).input().count());
        assertTrue(furnace(F1).input().empty());
        assertTrue(rig.ledger.furnaces().batch(F1).isEmpty());
        assertTrue(holder(F1).isEmpty());
        assertTrue(rig.ledger.furnaces().free(F1, clock.tick()).isEmpty(), "left alone for a while");
    }

    @Test
    void foreignFuelInTheOnlyFurnaceFailsAsOccupied() {
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 8, COAL, 2);
        StartSmelt task = start(map(INGOT, 8));
        leaveAStickIn(F1);

        assertEquals(Status.FAILED, clock.run(task));

        assertEquals("furnace_occupied", task.reason());
        assertTrue(rig.ledger.furnaces().batches().isEmpty());
        assertTrue(holder(F1).isEmpty());
    }

    @Test
    void noFurnaceLeftByTheTimeItStartsFails() {
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2);
        StartSmelt task = start(map(INGOT, 11));
        rig.ledger.furnaces("other").open(F1, RecipeTable.vanilla().get("minecraft:stone"), COAL, "x", 0);

        assertEquals(Status.FAILED, clock.run(task));

        assertEquals(StartSmelt.NO_FURNACE, task.reason());
        assertEquals("other", rig.ledger.furnaces().batch(F1).orElseThrow().owner());
    }

    @Test
    void fuelAlreadyInTheSlotIsBurntFirst() {
        rig.furnaces(F1);
        Seen other = rig.body("o", new Cell(4, 64, 4)).give(COAL, 2);
        other.furnace(F1, FurnaceOrder.fuel(COAL, 2));
        rig.known(NEAR, RAW_IRON, 11, COAL, 2);

        assertEquals(Status.DONE, clock.run(start(map(INGOT, 11))));

        assertTrue(a.calls("furnace").stream().noneMatch(c -> ((FurnaceOrder) c.args().get(1)).kind() == FurnaceOrder.Kind.FUEL));
        assertEquals(2, a.count(COAL), "the coal it brought is still carried");
    }

    @Test
    void cancelledBeforeTheLoadLeavesNoBatchAndNoClaim() {
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2);
        StartSmelt task = start(map(INGOT, 11));
        for (int i = 0; i < 3000 && rig.ledger.furnaces().batch(F1).isEmpty(); i++) clock.once(t -> { }, task);
        assertTrue(rig.ledger.furnaces().batch(F1).orElseThrow().busy);

        task.cancel();

        assertEquals(Status.FAILED, task.tick(clock.tick()));
        assertEquals("cancelled", task.reason());
        assertTrue(rig.ledger.furnaces().batch(F1).isEmpty());
        assertTrue(holder(F1).isEmpty());
        assertFalse(a.busy());
        task.cancel();
    }

    @Test
    void cancelledWhileFetchingLeavesNothingBehind() {
        rig.spotsAt(SPOT);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2, FURNACE, 1);
        StartSmelt task = start(map(INGOT, 11));
        clock.once(t -> { }, task);

        task.cancel();

        assertEquals(Status.FAILED, task.tick(clock.tick()));
        assertTrue(rig.ledger.furnaces().batches().isEmpty());
        assertTrue(rig.ledger.reservations(clock.tick()).isEmpty());
    }

    @Test
    void nothingToLoadFails() {
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2);
        StartSmelt task = start(map(INGOT, 11));
        rig.world.container(NEAR).orElseThrow().remove(RAW_IRON, 11);

        assertEquals(Status.FAILED, clock.run(task));

        assertEquals(StartSmelt.NO_INPUT, task.reason());
        assertTrue(rig.ledger.furnaces().batches().isEmpty());
        assertTrue(holder(F1).isEmpty());
    }

    @Test
    void cobblestoneSmeltCraftsItsFurnaceFromSurplusCobblestoneAndSmeltsTheRest() {
        rig.world.set(TABLE, "minecraft:crafting_table");
        rig.ledger.noteStation(Station.CRAFTING_TABLE, TABLE);
        rig.spotsAt(SPOT);
        rig.known(NEAR, COBBLE, 20, COAL, 2);

        StartSmelt task = start(map("minecraft:stone", 4));
        assertEquals(Status.DONE, clock.run(task));

        assertEquals(FURNACE, BlockState.name(rig.world.state(SPOT)));
        FurnaceState state = furnace(SPOT);
        assertEquals(COBBLE, state.input().item());
        assertEquals(4, state.input().count());
        assertTrue(state.lit());
        assertEquals(8, rig.count(NEAR, COBBLE), "20 - 8 furnace - 4 smelted leaves 8 in chest");
    }
}
