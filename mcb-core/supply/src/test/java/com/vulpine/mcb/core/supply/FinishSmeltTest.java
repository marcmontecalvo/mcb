package com.vulpine.mcb.core.supply;

import static com.vulpine.mcb.core.supply.Rig.NEAR;
import static com.vulpine.mcb.core.supply.Rig.map;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.COAL;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.F1;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.INGOT;
import static com.vulpine.mcb.core.supply.SmeltPlanTest.RAW_IRON;
import static com.vulpine.mcb.core.supply.StartSmeltTest.until;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.crew.CrewFurnaces;
import com.vulpine.mcb.core.crew.CrewFurnaces.Batch;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Come back to a loaded furnace, take what cooked and put it in the chests; what still cooks stays booked. */
class FinishSmeltTest {
    private Rig rig;
    private Seen a;
    private Ticker clock;
    private Batch batch;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        a = rig.body("a");
        clock = rig.ticker();
        rig.furnaces(F1);
        rig.known(NEAR, RAW_IRON, 11, COAL, 2);
        var order = SmeltPlan.plan(rig.ledger, "a", map(INGOT, 11), 0).orElseThrow();
        assertEquals(Status.DONE, clock.run(new StartSmelt(rig.ledger, a, order)));
        batch = rig.ledger.furnaces().batch(F1).orElseThrow();
    }

    @Test
    void nothingIsReadyBeforeTheBatchHasCooked() {
        assertTrue(FinishSmelt.next(rig.ledger, a, clock.tick()).isEmpty());
    }

    @Test
    void aCookedBatchIsTakenAndStowed() {
        until(clock, batch.readyTick);
        FinishSmelt task = FinishSmelt.next(rig.ledger, a, clock.tick()).orElseThrow();

        assertEquals(Status.DONE, clock.run(task));

        assertEquals(11, task.got());
        assertEquals(11, rig.count(NEAR, INGOT));
        assertEquals(0, a.count(INGOT));
        assertTrue(rig.ledger.furnaces().batch(F1).isEmpty());
        assertTrue(rig.claims.owner(CrewFurnaces.key(F1), clock.tick()).isEmpty());
        assertTrue(rig.ledger.furnaces().pendingOutput().isEmpty());
        assertTrue(rig.ledger.furnaces().free(F1, clock.tick()).isPresent(), "free for the next batch");
    }

    @Test
    void aBatchKeptByAnotherBodyIsCollectedWhenNoneOfItsOwnIsReady() {
        Seen b = rig.body("b");
        until(clock, batch.readyTick);

        assertEquals(Status.DONE, clock.run(FinishSmelt.next(rig.ledger, b, clock.tick()).orElseThrow()));

        assertEquals(11, rig.count(NEAR, INGOT));
    }

    @Test
    void takingEarlyLeavesTheRestCookingAndBooked() {
        until(clock, clock.tick() + 1000);
        FinishSmelt task = new FinishSmelt(rig.ledger, a, batch);

        assertEquals(Status.DONE, clock.run(task));

        int got = task.got();
        assertTrue(got >= 4 && got <= 6, "about 5 of 11 cooked: " + got);
        assertEquals(got, rig.count(NEAR, INGOT));
        Batch left = rig.ledger.furnaces().batch(F1).orElseThrow();
        assertEquals(11 - got, left.count);
        assertFalse(left.busy);
        assertTrue(left.readyTick > clock.tick() && left.readyTick <= clock.tick() + 200L * left.count);
        assertEquals(java.util.Optional.of("job"), rig.claims.owner(CrewFurnaces.key(F1), clock.tick()));
    }

    @Test
    void aFurnaceSomeoneElseEmptiedIsDropped() {
        until(clock, batch.readyTick);
        Seen other = rig.body("o", new Cell(4, 64, 4));
        other.furnace(F1, FurnaceOrder.take());
        FinishSmelt task = FinishSmelt.next(rig.ledger, a, clock.tick()).orElseThrow();

        assertEquals(Status.FAILED, clock.run(task));

        assertEquals("furnace_was_emptied", task.reason());
        assertTrue(rig.ledger.furnaces().batch(F1).isEmpty());
    }

    @Test
    void aFurnaceThatCannotBeUsedIsTriedAgainLater() {
        until(clock, batch.readyTick);
        rig.world.set(F1, "minecraft:air");
        FinishSmelt task = FinishSmelt.next(rig.ledger, a, clock.tick()).orElseThrow();

        assertEquals(Status.FAILED, clock.run(task));

        assertFalse(batch.busy);
        assertTrue(batch.retryTick > clock.tick());
        assertTrue(rig.ledger.furnaces().ready(null, clock.tick()).isEmpty(), "not before the retry");
        assertTrue(rig.ledger.furnaces().unemptied(clock.tick()).isPresent());
    }

    @Test
    void aFurnaceGoneColdWithInputLeftIsLeftAlone() {
        until(clock, clock.tick() + 1000);
        Seen other = rig.body("o", new Cell(4, 64, 4));
        // The furnace was broken and put back, cold, with someone else's raw iron in it: the batch cannot finish.
        rig.world.set(F1, "minecraft:air");
        rig.world.set(F1, "minecraft:furnace");
        other.give(RAW_IRON, 3);
        other.furnace(F1, FurnaceOrder.load(RAW_IRON, 3));
        FinishSmelt task = new FinishSmelt(rig.ledger, a, batch);

        assertEquals(Status.FAILED, clock.run(task));

        assertEquals("smelt_incomplete", task.reason());
        assertTrue(rig.ledger.furnaces().batch(F1).isEmpty());
        assertTrue(rig.ledger.furnaces().free(F1, clock.tick()).isEmpty());
    }

    @Test
    void cancelledOnTheWayKeepsTheBatchForLater() {
        until(clock, batch.readyTick);
        FinishSmelt task = FinishSmelt.next(rig.ledger, a, clock.tick()).orElseThrow();
        clock.once(t -> { }, task);
        assertTrue(batch.busy);

        task.cancel();

        assertEquals(Status.FAILED, task.tick(clock.tick()));
        assertFalse(batch.busy);
        assertTrue(rig.ledger.furnaces().batch(F1).isPresent());
        task.cancel();
    }
}
