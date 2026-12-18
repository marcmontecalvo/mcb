package com.vulpine.mcb.core.supply;

import static com.vulpine.mcb.core.supply.Rig.ANDESITE;
import static com.vulpine.mcb.core.supply.Rig.FAR;
import static com.vulpine.mcb.core.supply.Rig.MID;
import static com.vulpine.mcb.core.supply.Rig.NEAR;
import static com.vulpine.mcb.core.supply.Rig.PLANKS;
import static com.vulpine.mcb.core.supply.Rig.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.sim.SimHuman;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** One body fetching from chests in the simulator: real walks, real container rules, people behind its back. */
class FetchTest {
    private static final Cell HUMAN_AT = new Cell(5, 64, 9);

    private Rig rig;
    private Seen bot;
    private Ticker clock;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        bot = rig.body("a");
        clock = rig.ticker();
    }

    private static String at(ContainerOp op, Cell c) {
        return op + "@" + c.text();
    }

    private Fetch fetch(Object... kv) {
        return rig.ledger.fetch(bot, map(kv));
    }

    // ---- the plain trips ----

    @Test
    void singleChestFetch() {
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(64, bot.count(PLANKS));
        assertEquals(36, rig.count(NEAR, PLANKS));
        assertEquals(36, rig.ledger.container(NEAR).orElseThrow().contents().get(PLANKS));
        assertEquals(map(PLANKS, 64), f.result().got());
        assertTrue(f.result().shortBy().isEmpty());
        assertEquals("", f.reason());
        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR)), bot.ops());
    }

    /** At the chest for planks anyway, a body with no food takes bread along, up to what it keeps. */
    @Test
    void aFetchWithFoodAlongTakesBreadFromTheChestItVisits() {
        rig.known(NEAR, PLANKS, 100, "minecraft:bread", 30);
        Fetch f = fetch(PLANKS, 64).foodAlong();
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(64, bot.count(PLANKS));
        assertEquals(SupplyRules.FOOD_KEEP, bot.count("minecraft:bread"));
        assertTrue(f.result().shortBy().isEmpty(), "food is never what the trip is short of");
    }

    /** Food alone is no reason for a trip: with nothing else wanted it does not walk to the chest. */
    @Test
    void aFetchWithFoodAlongAndNothingWantedStaysPut() {
        rig.known(NEAR, "minecraft:bread", 30);
        Fetch f = fetch().foodAlong();
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(0, bot.count("minecraft:bread"));
        assertTrue(bot.ops().isEmpty());
    }

    /** Bread in a far chest only: the trip ends at the planks and does not walk on for food. */
    @Test
    void aFetchWithFoodAlongDoesNotWalkOnForFood() {
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR, "minecraft:bread", 30);
        Fetch f = fetch(PLANKS, 64).foodAlong();
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR)), bot.ops());
    }

    @Test
    void anAvoidedChestIsNoSourceEvenWhenNearest() {
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64).avoid(List.of(NEAR)).withoutCrafting();
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(List.of(at(ContainerOp.WITHDRAW, FAR)), bot.ops());
        assertEquals(100, rig.count(NEAR, PLANKS));
    }

    @Test
    void walksWithReachToUseGoal() {
        rig.known(NEAR, PLANKS, 100);
        clock.run(fetch(PLANKS, 64));
        assertEquals(Goal.reachToUse(NEAR), bot.calls("goTo").getFirst().args().getFirst());
    }

    @Test
    void alreadyCarryingTheWantIsDoneAtOnce() {
        bot.give(PLANKS, 64);
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);
        assertEquals(Status.DONE, f.tick(0));
        assertTrue(bot.calls().isEmpty());
        assertTrue(f.result().got().isEmpty());
    }

    @Test
    void wantIsATotalNotADelta() {
        bot.give(PLANKS, 40);
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(64, bot.count(PLANKS));
        assertEquals(map(PLANKS, 24), f.result().got());
    }

    @Test
    void loadLargerThanOneChestVisitsNearestFirst() {
        rig.known(FAR, PLANKS, 40);
        rig.known(NEAR, PLANKS, 40);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR), at(ContainerOp.WITHDRAW, FAR)), bot.ops());
        assertEquals(64, bot.count(PLANKS));
        assertEquals(0, rig.count(NEAR, PLANKS));
        assertEquals(16, rig.count(FAR, PLANKS));
    }

    @Test
    void severalItemsInPriorityOrderFromOneChest() {
        rig.known(NEAR, PLANKS, 64, "minecraft:glass", 10, "minecraft:oak_log", 20);
        Fetch f = fetch(PLANKS, 64, "minecraft:oak_log", 20, "minecraft:glass", 10);
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(1, bot.calls("container").size());
        assertEquals(map(PLANKS, 64, "minecraft:oak_log", 20, "minecraft:glass", 10), f.result().got());
    }

    @Test
    void firstItemsAreLoadedBeforeTheRest() {
        // Room for one stack only: the build is short of logs right now, so logs win the slot.
        bot.give("minecraft:dirt", 64 * 35);
        rig.known(NEAR, PLANKS, 64, "minecraft:oak_log", 64);
        Fetch f = fetch(PLANKS, 64, "minecraft:oak_log", 64).first(List.of("minecraft:oak_log"));
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(64, bot.count("minecraft:oak_log"));
        assertEquals(0, bot.count(PLANKS));
    }

    // ---- making room ----

    @Test
    void makesRoomByDepositingWhatIsNeitherWantedNorEssential() {
        bot.give(ANDESITE, 64 * 25).give("minecraft:iron_pickaxe", 1).give("minecraft:bread", 4)
            .give("minecraft:scaffolding", 10);
        rig.known(NEAR, PLANKS, 576);
        rig.known(MID);
        Fetch f = fetch(PLANKS, 576);

        assertEquals(Status.DONE, clock.run(f));

        // NEAR has 18 free slots, too few for 25 slots of andesite: the empty chest takes it.
        assertEquals(List.of(at(ContainerOp.DEPOSIT, MID), at(ContainerOp.WITHDRAW, NEAR)), bot.ops());
        assertEquals(64 * 25, rig.count(MID, ANDESITE));
        assertEquals(576, bot.count(PLANKS));
        assertEquals(0, bot.count(ANDESITE));
        assertEquals(1, bot.count("minecraft:iron_pickaxe"));
        assertEquals(4, bot.count("minecraft:bread"));
        assertEquals(10, bot.count("minecraft:scaffolding"));
        assertTrue(f.result().shortBy().isEmpty());
    }

    @Test
    void depositGoesToTheEmptiestChestWhenNoneHasRoom() {
        bot.give(ANDESITE, 64 * 25);
        // Both chests are too full for 25 slots; MID holds fewer items.
        rig.known(NEAR, PLANKS, 576, "minecraft:glass", 64 * 10);
        rig.known(MID, "minecraft:glass", 64 * 4);
        rig.known(FAR, PLANKS, 576);
        Fetch f = fetch(PLANKS, 768);
        clock.run(f);
        assertEquals(at(ContainerOp.DEPOSIT, MID), bot.ops().getFirst());
    }

    @Test
    void keptItemsAreNeverDeposited() {
        bot.give(ANDESITE, 64 * 25).give("minecraft:iron_pickaxe", 1).give("minecraft:bread", 4)
            .give("minecraft:scaffolding", 10);
        rig.known(NEAR, PLANKS, 576);
        rig.known(MID);
        Fetch f = fetch(PLANKS, 576).keep(List.of(ANDESITE));

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(64 * 25, bot.count(ANDESITE));
        assertTrue(bot.ops().stream().noneMatch(o -> o.startsWith("DEPOSIT")));
        // Only 8 free slots: the rest cannot be carried and the fetch ends short.
        assertEquals(64 * 8, bot.count(PLANKS));
        assertEquals(map(PLANKS, 64), f.result().shortBy());
    }

    @Test
    void fullInventoryOfEssentialsEndsShortWithoutAShortfall() {
        bot.give("minecraft:dirt", 64 * 36);
        rig.known(NEAR, PLANKS, 200);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertTrue(bot.calls().isEmpty());
        assertEquals(map(PLANKS, 64), f.result().shortBy());
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    @Test
    void freeSlotsDepositsJunkEvenWhenTheWithdrawFits() {
        bot.give(ANDESITE, 64 * 34).give("minecraft:iron_pickaxe", 1);
        rig.known(NEAR, PLANKS, 64);
        rig.known(MID);
        Fetch f = fetch(PLANKS, 64).freeSlots(2);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(64, bot.count(PLANKS));
        assertTrue(bot.inventory().freeSlots() >= 2, "freeSlots=" + bot.inventory().freeSlots());
        assertTrue(rig.count(NEAR, ANDESITE) + rig.count(MID, ANDESITE) > 0, "junk was deposited to leave spare slots");
    }

    @Test
    void freeSlotsFinishesCleanlyWhenNoChestHasRoomForDeposits() {
        bot.give("minecraft:dirt", 64 * 35);
        rig.known(NEAR, PLANKS, 64);
        Fetch f = fetch(PLANKS, 64).freeSlots(2);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(64, bot.count(PLANKS));
        assertEquals(0, bot.inventory().freeSlots());
    }

    @Test
    void containerFullOnDepositPeeksTheChestAndDepositsWhatItCanTake() {
        bot.give(ANDESITE, 64 * 25);
        rig.known(NEAR, PLANKS, 768);
        Cell spare = rig.known(MID);
        rig.put(spare, "minecraft:glass", 64 * 10); // a human filled it after the ledger saw it
        Fetch f = fetch(PLANKS, 768);

        assertEquals(Status.DONE, clock.run(f));

        // The chest turns out to hold 17 free slots, not 27: the whole load is refused (the simulator's
        // container ops are all or nothing) and the peek shows why. The deposit goes on elsewhere
        // and the planks follow; nothing is lost on the way.
        List<String> ops = bot.ops();
        assertEquals(List.of(at(ContainerOp.DEPOSIT, MID), at(ContainerOp.PEEK, MID)), ops.subList(0, 2));
        assertEquals(at(ContainerOp.WITHDRAW, NEAR), ops.getLast());
        assertEquals(768, bot.count(PLANKS));
        assertEquals(64 * 25, rig.count(MID, ANDESITE) + rig.count(NEAR, ANDESITE) + bot.count(ANDESITE));
        assertTrue(f.result().shortBy().isEmpty());
    }

    // ---- stale knowledge ----

    @Test
    void humanEmptiesChestWhileBodyWalks() {
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR, PLANKS, 100);
        rig.sim.addHuman(SimHuman.scripted("h", HUMAN_AT).at(3).take(NEAR, map(PLANKS, 100)));
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(64, bot.count(PLANKS));
        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR), at(ContainerOp.PEEK, NEAR),
            at(ContainerOp.WITHDRAW, FAR)), bot.ops());
        assertTrue(rig.ledger.container(NEAR).orElseThrow().contents().isEmpty());
        assertTrue(f.result().shortBy().isEmpty());
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    @Test
    void humanTakingSomeLeavesAPartialLoadAndTheRestComesFromElsewhere() {
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR, PLANKS, 100);
        rig.sim.addHuman(SimHuman.scripted("h", HUMAN_AT).at(3).take(NEAR, map(PLANKS, 90)));
        Fetch f = fetch(PLANKS, 64);

        clock.run(f);

        assertEquals(64, bot.count(PLANKS));
        assertEquals(Status.DONE, f.tick(9999));
        assertEquals(0, rig.count(NEAR, PLANKS));
    }

    @Test
    void nothingElseToFindEndsShortAndReportsTheShortfallOnceAcrossFetches() {
        rig.known(NEAR, PLANKS, 100);
        rig.sim.addHuman(SimHuman.scripted("h", HUMAN_AT).at(3).take(NEAR, map(PLANKS, 100)));
        List<Map<String, Integer>> heard = new ArrayList<>();
        rig.ledger.onShortfall(heard::add);
        Fetch first = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(first));

        assertEquals(map(PLANKS, 64), first.result().shortBy());
        assertTrue(first.result().got().isEmpty());
        assertEquals(List.of(map(PLANKS, 64)), heard);

        Fetch second = fetch(PLANKS, 64);
        assertEquals(Status.DONE, clock.run(second));

        assertEquals(1, heard.size());
        assertEquals(map(PLANKS, 64), rig.ledger.shortfall());
    }

    @Test
    void stockThatACraftCouldMakeIsCraftedNotShort() {
        rig.known(NEAR, "minecraft:oak_log", 10);
        Fetch f = fetch(PLANKS, 8);
        assertEquals(Status.DONE, clock.run(f));
        assertTrue(f.result().shortBy().isEmpty());
        assertEquals(8, bot.count(PLANKS));
        assertEquals(0, bot.count("minecraft:oak_log"));
        assertEquals(8, rig.count(NEAR, "minecraft:oak_log"));
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    @Test
    void stockOnlyReservedByAnotherBodyIsNoShortfall() {
        rig.known(NEAR, PLANKS, 64);
        rig.body("b");
        rig.ledger.reserve("b", NEAR, map(PLANKS, 64), 0);
        Fetch f = fetch(PLANKS, 64);
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(map(PLANKS, 64), f.result().shortBy());
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    @Test
    void chestBrokenWhileWalkingIsForgottenAndTheFetchReplans() {
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR, PLANKS, 100);
        rig.sim.addHuman(SimHuman.scripted("h", HUMAN_AT).at(3).breakBlock(NEAR));
        Fetch f = fetch(PLANKS, 64);

        clock.run(f);

        assertEquals(64, bot.count(PLANKS));
        assertEquals(List.of(at(ContainerOp.WITHDRAW, FAR)), bot.ops());
        assertTrue(rig.ledger.container(NEAR).isEmpty());
    }

    // ---- peeking ----

    @Test
    void unknownChestFartherThanTheStockIsNeverOpened() {
        rig.known(NEAR, PLANKS, 100);
        rig.unknown(FAR, PLANKS, 100);
        assertEquals(Status.DONE, clock.run(fetch(PLANKS, 64)));
        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR)), bot.ops());
    }

    @Test
    void unknownChestNearerThanTheStockIsPeekedFirst() {
        Cell closer = rig.unknown(new Cell(5, 64, 0), PLANKS, 100);
        rig.known(NEAR, PLANKS, 100);
        assertEquals(Status.DONE, clock.run(fetch(PLANKS, 64)));
        assertEquals(List.of(at(ContainerOp.PEEK, closer), at(ContainerOp.WITHDRAW, closer)), bot.ops());
        assertEquals(100 - 64, rig.count(closer, PLANKS));
    }

    @Test
    void unknownChestIsPeekedWhenKnownStockDoesNotCoverTheWant() {
        rig.known(NEAR, PLANKS, 30);
        rig.unknown(FAR, PLANKS, 50);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        // Having walked to FAR to look, the body is nearest to it: FAR is emptied first.
        assertEquals(List.of(at(ContainerOp.PEEK, FAR), at(ContainerOp.WITHDRAW, FAR),
            at(ContainerOp.WITHDRAW, NEAR)), bot.ops());
        assertEquals(64, bot.count(PLANKS));
    }

    @Test
    void unknownChestsAreAllPeekedWhenNothingIsKnown() {
        rig.unknown(NEAR);
        rig.unknown(MID, PLANKS, 80);
        Fetch f = fetch(PLANKS, 64);
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(List.of(at(ContainerOp.PEEK, NEAR), at(ContainerOp.PEEK, MID), at(ContainerOp.WITHDRAW, MID)),
            bot.ops());
    }

    // ---- busy ----

    @Test
    void aBusyBodyIsRetriedNextTick() {
        rig.known(NEAR, PLANKS, 100);
        bot.goTo(Goal.standOn(new Cell(3, 64, 0))); // someone else's action is running
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.RUNNING, f.tick(0));
        assertEquals(Status.DONE, clock.run(f));
        assertEquals(64, bot.count(PLANKS));
    }

    // ---- claims, reservations, cancel ----

    @Test
    void reservationIsVisibleInTheSnapshotWhileWalking() {
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);
        clock.once(t -> {}, f);
        clock.once(t -> {}, f);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> held = (List<Map<String, Object>>) rig.ledger.snapshot(clock.tick()).get("reservations");
        assertEquals(1, held.size());
        assertEquals("a", held.getFirst().get("body"));
        assertEquals(NEAR.text(), held.getFirst().get("cell"));
        assertEquals(PLANKS, held.getFirst().get("item"));
        assertEquals(64, held.getFirst().get("count"));
        assertEquals(Status.RUNNING, f.tick(clock.tick()));
    }

    @Test
    void cancelMidWalkReleasesEverything() {
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);
        clock.once(t -> {}, f);
        clock.once(t -> {}, f);
        assertFalse(rig.ledger.reservations(clock.tick()).isEmpty());

        f.cancel();

        assertEquals(Status.FAILED, f.tick(clock.tick()));
        assertEquals("cancelled", f.reason());
        assertTrue(rig.ledger.reservations(clock.tick()).isEmpty());
        assertFalse(bot.busy());
        assertTrue(rig.claims.keysOf("a", clock.tick()).isEmpty());
        f.cancel();
        assertEquals("cancelled", f.reason());
    }

    @Test
    void cancelBeforeTheFirstTickIsFailedToo() {
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);
        f.cancel();
        assertEquals(Status.FAILED, f.tick(0));
        assertTrue(bot.calls().isEmpty());
    }

    @Test
    void cancelAfterDoneChangesNothing() {
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);
        assertEquals(Status.DONE, clock.run(f));
        f.cancel();
        assertEquals(Status.DONE, f.tick(9999));
        assertEquals("", f.reason());
    }

    @Test
    void theContainerClaimIsHeldDuringTheOpAndReleasedAfterEvery() {
        rig.known(NEAR, PLANKS, 40);
        rig.known(FAR, PLANKS, 40);
        List<Boolean> heldAtOp = new ArrayList<>();
        bot.beforeContainer(c -> heldAtOp.add(
            rig.claims.owner(ClaimKey.container(c), clock.tick()).filter("a"::equals).isPresent()));
        Fetch f = fetch(PLANKS, 64);

        // A claim lives only inside the tick of an op: every tick starts with none held.
        clock.run(5000, t -> assertTrue(rig.claims.keysOf("a", t).isEmpty()), f);

        assertEquals(List.of(true, true), heldAtOp);
        assertTrue(rig.claims.keysOf("a", clock.tick()).isEmpty());
    }

    @Test
    void aClaimHeldByAnotherBodyMakesTheFetchWait() {
        rig.known(NEAR, PLANKS, 100);
        rig.claims.claim(ClaimKey.container(NEAR), "someone", 0, 90);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        // The body is at the chest well before tick 90; the claim frees itself then and the op follows on that tick.
        assertEquals(90, bot.calls("container").getFirst().tick());
    }

    @Test
    void settledOpHandsOverOnTheSameTick() {
        rig.known(NEAR, PLANKS, 40);
        rig.known(FAR, PLANKS, 40);
        Fetch f = fetch(PLANKS, 64);
        clock.run(f);

        List<Seen.Call> calls = bot.calls();
        // goTo NEAR, op NEAR, goTo FAR, op FAR: the walk starts on the tick the previous op settled.
        assertEquals(List.of("goTo", "container", "goTo", "container"), calls.stream().map(Seen.Call::op).toList());
        assertEquals(calls.get(1).tick(), calls.get(2).tick());
        assertEquals(0, calls.get(0).tick());
    }

    @Test
    void theOpIsAdmittedOnTheTickAfterTheWalkArrives() {
        rig.known(NEAR, PLANKS, 100);
        long[] lastWalking = {-1};
        clock.run(5000, t -> {
            if (bot.busy()) lastWalking[0] = t;
        }, fetch(PLANKS, 64));
        List<Seen.Call> calls = bot.calls();
        // The simulator settles the walk after the job ticked; the job sees it on the next tick.
        assertTrue(lastWalking[0] > 0, "the body never walked");
        assertEquals(lastWalking[0] + 1, calls.get(1).tick());
    }

    @Test
    void resultReportsProgressBeforeTheEnd() {
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);
        assertTrue(f.result().got().isEmpty());
        clock.once(t -> {}, f);
        assertEquals(Status.RUNNING, f.tick(1));
        assertEquals(map(PLANKS, 64), f.result().shortBy());
    }

    @Test
    void anEndedFetchKeepsItsResultWhateverTheBodyDoesNext() {
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);
        clock.run(f);
        bot.give(PLANKS, 500);
        assertEquals(map(PLANKS, 64), f.result().got());
        assertEquals(Status.DONE, f.tick(9999));
    }
}
