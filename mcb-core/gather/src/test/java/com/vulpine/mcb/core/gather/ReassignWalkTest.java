package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * What a body is asked for is set again when another body is done or joins: crafted wants are divided anew, a raw want
 * stays the team's whole and the body works a piece of it. A walk goes on when its reason stands (what it walks for is
 * still wanted); it stops when what the body is asked for is emptied or no longer has what the walk is for.
 */
class ReassignWalkTest {
    private static final String SAND = "minecraft:sand", DIRT = "minecraft:dirt";
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private GatherJob job;

    private GatherWorker start(Map<String, Object> payload) {
        var made = GatherJob.factory(rig.pack, ReachFixtures::world, rig.stocks);
        rig.hub.register(GatherJob.KIND, (request, context) -> {
            Job created = made.create(request, context);
            job = (GatherJob) created;
            return created;
        });
        rig.hub.start(new JobRequest("g", GatherJob.KIND, payload), rig, List.copyOf(rig.bodies.values()));
        return job.worker("bot");
    }

    /** Runs until the worker walks as this kind of task. */
    private void until(GatherWorker worker, Class<? extends WorkTask> kind) {
        for (int i = 0; i < 400 && !(kind.isInstance(worker.task()) && worker.ops.active()); i++) rig.tick();
        assertTrue(kind.isInstance(worker.task()) && worker.ops.active(), "no " + kind.getSimpleName() + " walk: " + worker.task());
    }

    /** A body holding sand, with the chest it is told to deliver to far off. */
    private GatherWorker delivering(Map<String, Integer> want) {
        rig.chest(12, 64, 0, Map.of());
        bot.give(SAND, 5);
        if (want.containsKey(DIRT)) bot.give(DIRT, want.get(DIRT));
        var worker = start(Map.of("want", want, "starter_tools", false, "deliver", Map.of("container", List.of(12, 64, 0))));
        until(worker, Delivery.class);
        return worker;
    }

    private GatherWorker mining(Map<String, Integer> want) {
        for (int x = 12; x < 16; x++) for (int z = -2; z < 3; z++) rig.put(x, 64, z, SAND);
        var worker = start(Map.of("want", want, "starter_tools", false, "explore_cap", 0));
        until(worker, MineBlocks.class);
        return worker;
    }

    @Test
    void aDeliveryWalkGoesOnWhenTheShareChangesButStillWantsWhatItBrings() {
        var worker = delivering(Map.of(SAND, 5));
        var walk = worker.task();
        worker.reassign(Map.of(SAND, 4));
        assertSame(walk, worker.task());
        assertTrue(worker.ops.active(), "the walk to the chest went on");
        rig.tick();
        assertSame(walk, worker.task());
    }

    @Test
    void aDeliveryWalkGoesOnWhenAnotherWantIsAdded() {
        var worker = delivering(Map.of(SAND, 5));
        worker.reassign(Map.of(SAND, 5, "minecraft:gravel", 2));
        assertTrue(worker.ops.active());
    }

    @Test
    void aDeliveryWalkStopsWhenOneOfTheItemsItCarriesIsDropped() {
        var worker = delivering(Map.of(SAND, 5, DIRT, 3));
        worker.reassign(Map.of(SAND, 5));
        assertFalse(worker.ops.active(), "its cargo is no longer the share's");
    }

    @Test
    void aDeliveryWalkStopsWhenTheShareIsEmptied() {
        var worker = delivering(Map.of(SAND, 5));
        worker.reassign(Map.of());
        assertFalse(worker.ops.active());
        assertEquals(5, bot.count(SAND), "what it holds stays held");
    }

    @Test
    void aDeliveryWalkStopsWhenWhatItBringsIsNoLongerInTheShare() {
        var worker = delivering(Map.of(SAND, 5, DIRT, 3));
        worker.reassign(Map.of(DIRT, 3));
        assertFalse(worker.ops.active());
        assertEquals(5, bot.count(SAND));
    }

    @Test
    void aWalkToMineGoesOnWhenTheShareChanges() {
        var worker = mining(Map.of(SAND, 20));
        var walk = worker.task();
        worker.reassign(Map.of(SAND, 12));
        assertSame(walk, worker.task());
        assertTrue(worker.ops.active());
    }

    @Test
    void aWalkToMineThatWasKeptWrapsUpWhereItEndsAndTheNextWorkIsSizedByTheNewShare() {
        var worker = mining(Map.of(SAND, 20));
        var walk = worker.task();
        worker.reassign(Map.of(SAND, 3));
        for (int i = 0; i < 600 && worker.task() == walk; i++) rig.tick();
        assertNotSame(walk, worker.task(), "it wrapped up");
        for (int i = 0; i < 600 && bot.count(SAND) < 3; i++) rig.tick();
        assertTrue(bot.count(SAND) >= 3);
        assertTrue(bot.count(SAND) <= 3 + 1, "sized by the share of 3, not the 20 it began with: " + bot.count(SAND));
    }

    @Test
    void aDeliveryWalkThatWasKeptStillDeliversAtTheChest() {
        var worker = delivering(Map.of(SAND, 5));
        worker.reassign(Map.of(SAND, 4));
        for (int i = 0; i < 600 && rig.chests.get(new Cell(12, 64, 0)).isEmpty(); i++) rig.tick();
        assertTrue(rig.chests.get(new Cell(12, 64, 0)).getOrDefault(SAND, 0) > 0, "delivered");
    }

    @Test
    void aDeliveryWalkDeliversEverythingHeldOfTheWantWhateverTheShare() {
        var worker = delivering(Map.of(SAND, 5));
        worker.reassign(Map.of(SAND, 4));
        for (int i = 0; i < 600 && rig.chests.get(new Cell(12, 64, 0)).isEmpty(); i++) rig.tick();
        assertEquals(5, rig.chests.get(new Cell(12, 64, 0)).getOrDefault(SAND, 0), "all of it: the job's wants are due, not a share");
        assertEquals(0, bot.count(SAND));
    }

    @Test
    void aWalkToMineThatWasKeptDigsOnceWhereItArrivesBeforeItWrapsUp() {
        var worker = mining(Map.of(SAND, 20));
        var walk = worker.task();
        worker.reassign(Map.of(SAND, 3));
        for (int i = 0; i < 600 && worker.task() == walk; i++) rig.tick();
        assertNotSame(walk, worker.task(), "it wrapped up");
        assertTrue(worker.ops.mined >= 1, "it dug where the walk ended: " + worker.ops.mined);
    }

    @Test
    void aWalkToMineStopsWhenTheShareIsEmptied() {
        var worker = mining(Map.of(SAND, 20));
        worker.reassign(Map.of());
        assertFalse(worker.ops.active());
    }

    @Test
    void aWalkToMineStopsWhenWhatItMinesIsNoLongerInTheShare() {
        var worker = mining(Map.of(SAND, 20));
        worker.reassign(Map.of(DIRT, 4));
        assertFalse(worker.ops.active());
    }

    @Test
    void aWalkToSearchGoesOnWhileThereIsAShareAndStopsWhenThereIsNone() {
        var worker = start(Map.of("want", Map.of(SAND, 20), "starter_tools", false));
        until(worker, Explore.class);
        worker.reassign(Map.of(SAND, 10));
        assertTrue(worker.ops.active());
        worker.reassign(Map.of());
        assertFalse(worker.ops.active());
    }

    @Test
    void aWalkWrappedUpBetweenPollsCountsEveryTickItRan() {
        var worker = start(Map.of("want", Map.of(SAND, 20), "starter_tools", false));
        until(worker, Explore.class);
        long began = rig.now;
        long before = worker.ops.walkTicks;
        for (int i = 0; i < 3; i++) rig.tick();
        assertTrue(worker.ops.active(), "still walking");
        worker.reassign(Map.of());
        assertFalse(worker.ops.active());
        assertEquals(before + (rig.now - began), worker.ops.walkTicks);
        worker.ops.cancel();
        assertEquals(before + (rig.now - began), worker.ops.walkTicks, "once");
    }

    private SupplyLedger ledger() {
        return new SupplyLedger("g", rig.hub.claims(), rig.world, rig.pack.items(), new RecipeBook(),
            StationSpots.reach(() -> ReachFixtures.world(rig.world)));
    }

    private Delivery trip(Delivery.Why why, Map<String, Integer> items) {
        var ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));
        return new Delivery(ops, ledger(), why, new Cell(12, 64, 0), () -> items, WalkRules.OPEN);
    }

    @Test
    void whatABringingTripWorksForIsWhatItBrings() {
        for (var why : List.of(Delivery.Why.DELIVER, Delivery.Why.BRING_HELP)) {
            var trip = trip(why, Map.of(COBBLE, 5));
            assertTrue(trip.serves(Set.of(COBBLE, LOG)), why.toString());
            assertFalse(trip.serves(Set.of(LOG)), why.toString());
        }
        assertFalse(trip(Delivery.Why.DELIVER, Map.of(COBBLE, 5, LOG, 2)).serves(Set.of(COBBLE)));
    }

    @Test
    void aTripThatMakesRoomServesOnlyWhatIsNotSought() {
        var trip = trip(Delivery.Why.MAKE_ROOM, Map.of(COBBLE, 5));
        assertTrue(trip.serves(Set.of(LOG)));
        assertFalse(trip.serves(Set.of(COBBLE)), "what the share now needs is not put away");
    }

    @Test
    void aTripForTheHelpOfOthersDoesNotDependOnTheShare() {
        assertTrue(trip(Delivery.Why.FETCH_HELP, Map.of(COBBLE, 5)).serves(Set.of(LOG)));
    }

    private GatherWorker chestFetching(Map<String, Integer> want) {
        CrewStock shared = new CrewStock(rig.world);
        Cell store = new Cell(-30, 64, 0);
        rig.chest(store.x(), store.y(), store.z(), Map.of("minecraft:oak_planks", 8, COBBLE, 8));
        shared.observe(store, Map.of("minecraft:oak_planks", 8, COBBLE, 8), 0, "other");
        rig.stocks = (req, ctx) -> shared;
        var worker = start(Map.of("want", want, "starter_tools", false, "explore_cap", 0));
        for (int i = 0; i < 400 && !(worker.task() instanceof ChestTrip && bot.busy()); i++) rig.tick();
        assertTrue(worker.task() instanceof ChestTrip && bot.busy(), "no ChestTrip walk: " + worker.task());
        return worker;
    }

    @Test
    void aWalkingChestTripStopsCleanlyWhenTheShareIsEmptied() {
        var worker = chestFetching(Map.of("minecraft:oak_planks", 4));
        var trip = (ChestTrip) worker.task();
        assertFalse(job.supply.reservations(rig.now).isEmpty());
        worker.reassign(Map.of());
        assertFalse(bot.busy(), "walking ChestTrip cancelled cleanly");
        assertTrue(trip.stoppedShort());
        assertTrue(job.supply.reservations(rig.now).isEmpty(), "reservations released");
    }

    @Test
    void aWalkingChestTripStopsCleanlyWhenTheShareChangesAndDoesNotPoisonFruitless() {
        var worker = chestFetching(Map.of("minecraft:oak_planks", 4));
        var first = (ChestTrip) worker.task();
        worker.reassign(Map.of(COBBLE, 4));
        assertFalse(bot.busy(), "old walk cancelled cleanly");
        assertTrue(first.stoppedShort());
        assertTrue(job.supply.reservations(rig.now).isEmpty());
        for (int i = 0; i < 600 && bot.count(COBBLE) < 4; i++) rig.tick();
        assertEquals(4, bot.count(COBBLE), "fruitless was not poisoned: fetched new want");
    }
}
