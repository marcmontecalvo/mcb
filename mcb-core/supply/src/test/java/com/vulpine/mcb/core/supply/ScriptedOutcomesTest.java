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
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Outcomes the simulator never produces: a walk that cannot arrive, a chest the world calls a
 * chest but the body cannot open, a deposit that moves part of the stack and then fails (the live
 * body's container ops are partial, the simulator's are all or nothing), a walk longer than a
 * reservation lives. Each test says exactly how every action ends.
 */
class ScriptedOutcomesTest {
    private static final String COBBLE = "minecraft:cobblestone";

    private Rig rig;
    private Scripted bot;
    private Ticker clock;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        bot = rig.scripted("a");
        clock = bot.ticker();
    }

    private static String at(ContainerOp op, Cell c) {
        return op + "@" + c.text();
    }

    private Fetch fetch(Object... kv) {
        return rig.ledger.fetch(bot.body, map(kv));
    }

    // ---- walking ----

    @Test
    void walkFailureSkipsTheChestForThisFetch() {
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR, PLANKS, 100);
        bot.unreachable.add(NEAR);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(List.of(at(ContainerOp.WITHDRAW, FAR)), bot.ops());
        assertEquals(2, bot.calls("goTo").size());
        assertTrue(rig.ledger.reservations(clock.tick()).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkHinderedByAnotherBodyOrTimeDoesNotWriteTheChestOff(String reason) {
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR, PLANKS, 100);
        bot.hindered.put(NEAR, reason);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR)), bot.ops(), "the same chest, asked again");
        assertEquals(2, bot.calls("goTo").size());
        assertTrue(f.unreachable().isEmpty());
        assertEquals(64, bot.count(PLANKS));
    }

    @Test
    void aWalkThatMadeNoProgressStillWritesTheChestOff() {
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR, PLANKS, 100);
        bot.hindered.put(NEAR, "stuck");
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(List.of(at(ContainerOp.WITHDRAW, FAR)), bot.ops());
    }

    @Test
    void everyWalkOfTheJobCarriesTheRulesTheJobHasAtThatMoment() {
        WalkRules first = WalkRules.OPEN.withProtected(Set.of(new Cell(3, 64, 3)));
        WalkRules later = WalkRules.OPEN.withReserved(map(PLANKS, 4));
        List<WalkRules> current = new ArrayList<>(List.of(first));
        rig.ledger.walkRules(current::getFirst);
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR);

        assertEquals(Status.DONE, clock.run(fetch(PLANKS, 64)));
        current.set(0, later);
        bot.give(ANDESITE, 10);
        assertEquals(Status.DONE, clock.run(rig.ledger.stow(bot.body)));

        assertEquals(List.of(first.withPurpose("chest"), later.withPurpose("chest")), bot.calls("goTo").stream().map(c -> c.args().get(1)).toList());
    }

    @Test
    void aJobThatSaysNothingWalksUnderTheOpenRules() {
        rig.known(NEAR, PLANKS, 100);

        assertEquals(Status.DONE, clock.run(fetch(PLANKS, 64)));

        assertEquals(WalkRules.OPEN.withPurpose("chest"), bot.calls("goTo").getFirst().args().get(1));
    }

    @Test
    void everyChestUnreachableFailsWithThatReason() {
        rig.known(NEAR, PLANKS, 100);
        rig.known(FAR, PLANKS, 100);
        bot.unreachable.add(NEAR);
        bot.unreachable.add(FAR);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.FAILED, clock.run(f));

        assertEquals("unreachable", f.reason());
        assertTrue(f.result().got().isEmpty());
        assertEquals(map(PLANKS, 64), f.result().shortBy());
        assertTrue(rig.ledger.reservations(clock.tick()).isEmpty());
        assertTrue(rig.ledger.shortfall().isEmpty());
        assertEquals(Status.FAILED, f.tick(9999));
        assertEquals(java.util.Set.of(NEAR, FAR), f.unreachable(), "both chests are named, not only the first");
    }

    @Test
    void anUnreadChestItCouldNotReachIsNamedAndNothingIsReportedShort() {
        rig.unknown(NEAR);
        bot.unreachable.add(NEAR);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.FAILED, clock.run(f));

        assertEquals("unreachable", f.reason());
        assertEquals(java.util.Set.of(NEAR), f.unreachable());
        assertTrue(rig.ledger.shortfall().isEmpty(), "what the chest holds is unknown, not missing");
    }

    @Test
    void aFetchThatEndedDoneNamesNoUnreachableChest() {
        rig.known(NEAR, PLANKS, 100);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertTrue(f.unreachable().isEmpty());
    }

    @Test
    void unreachableChestAfterSomethingWasGainedStillEndsDone() {
        rig.known(NEAR, PLANKS, 40);
        rig.known(FAR, PLANKS, 100);
        bot.unreachable.add(FAR);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(40, bot.count(PLANKS));
        assertEquals(map(PLANKS, 24), f.result().shortBy());
    }

    @Test
    void anUnreadChestItCouldNotReachAfterSomethingWasGainedReportsBothUnreachableAndShortfall() {
        rig.known(NEAR, PLANKS, 40);
        rig.unknown(FAR);
        bot.unreachable.add(FAR);
        List<Object> told = new ArrayList<>();
        rig.ledger.onShortfall(told::add);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(40, bot.count(PLANKS));
        assertEquals(map(PLANKS, 24), f.result().shortBy());
        assertEquals(Set.of(FAR), f.unreachable(), "the chest was never read");
        assertEquals(map(PLANKS, 24), rig.ledger.shortfall(), "missing planks are reported even with an unread unreachable chest");
        assertEquals(1, told.size());
    }

    @Test
    void aReadChestItCouldNotReachAfterSomethingWasGainedIsNamedToo() {
        rig.known(NEAR, PLANKS, 40);
        rig.known(FAR, PLANKS, 100);
        bot.unreachable.add(FAR);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(Set.of(FAR), f.unreachable());
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    @Test
    void aReadChestThatLacksTheItemsIsNotUnreachableAndTheShortfallIsTold() {
        rig.known(NEAR, PLANKS, 40);
        rig.known(FAR, COBBLE, 100);
        bot.unreachable.add(FAR);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertTrue(f.unreachable().isEmpty(), "the chest was read and holds no planks");
        assertEquals(map(PLANKS, 24), rig.ledger.shortfall(), "a genuine shortfall is still told");
    }

    /** A doubted chest reads as unopened until looked into again; once read and found lacking, the shortfall is real. */
    @Test
    void aDoubtedChestThatIsReadAgainAndLacksTheItemsStillReportsTheShortfall() {
        rig.known(NEAR, COBBLE, 100);
        rig.ledger.doubt(NEAR);
        assertTrue(rig.ledger.container(NEAR).orElseThrow().contents().isEmpty(), "the job sees it as unopened");
        List<Object> told = new ArrayList<>();
        rig.ledger.onShortfall(told::add);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertTrue(f.unreachable().isEmpty());
        assertEquals(map(PLANKS, 64), rig.ledger.shortfall(), "read again, it lacks the planks: really short");
        assertEquals(1, told.size());
        assertTrue(rig.ledger.container(NEAR).orElseThrow().known(), "the look ended the doubt");
    }

    @Test
    void peekFailureSkipsTheUnknownChest() {
        rig.unknown(NEAR);
        rig.known(FAR, PLANKS, 100);
        bot.unreachable.add(NEAR);

        assertEquals(Status.DONE, clock.run(fetch(PLANKS, 64)));

        assertEquals(64, bot.count(PLANKS));
    }

    @Test
    void aWalkLongerThanAReservationLivesKeepsTheReservation() {
        rig.known(NEAR, PLANKS, 100);
        bot.walkTicks = 700;
        Fetch f = fetch(PLANKS, 64);
        List<Integer> heldAt700 = new ArrayList<>();

        Status[] end = clock.run(5000, t -> {
            if (t == 700) heldAt700.add(rig.ledger.reservations(t).size());
        }, f);

        assertEquals(Status.DONE, end[0]);
        assertEquals(List.of(1), heldAt700);
        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR)), bot.ops());
    }

    // ---- the chest is not what the ledger thinks ----

    @Test
    void notAContainerForgetsTheCell() {
        rig.known(FAR, PLANKS, 100);
        Cell ghost = new Cell(5, 64, 0);
        rig.world.set(ghost, "minecraft:chest"); // the world says chest, the body finds none
        rig.ledger.addContainer(ghost);
        bot.container = (call, op, chest, asked) -> {
            if (chest.equals(ghost)) call.handle().fail("not_a_container", "");
            else bot.moveAsked(call, op, chest, asked);
        };
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertTrue(rig.ledger.container(ghost).isEmpty());
        assertEquals(64, bot.count(PLANKS));
    }

    @Test
    void inventoryFullWithNoMovementSkipsTheChestInsteadOfLooping() {
        // Two split stacks the inventory cannot report: the load believes 3 slots, only 1 is free.
        bot.reporting(map("minecraft:dirt", 64 * 33), 3);
        rig.known(NEAR, PLANKS, 192);
        int[] withdraws = {0};
        bot.container = (call, op, chest, asked) -> {
            if (op == ContainerOp.PEEK) {
                call.handle().done("", rig.contents(chest));
            } else if (withdraws[0]++ == 0) { // one stack fits, then the live body stops
                rig.world.container(chest).orElseThrow().remove(PLANKS, 64);
                bot.reporting(map("minecraft:dirt", 64 * 33, PLANKS, 64), 2);
                call.handle().fail("inventory_full", "moved 64");
            } else {
                call.handle().fail("inventory_full", "moved nothing");
            }
        };
        Fetch f = fetch(PLANKS, 192);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(64, bot.count(PLANKS));
        assertEquals(map(PLANKS, 128), f.result().shortBy());
        assertEquals(map(PLANKS, 64), f.result().got());
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    // ---- a chest that will not open ----

    private static final String TABLE = "minecraft:crafting_table";

    /** The chest refuses to open while anything lies on its lid, as the body does. */
    private void lidBlocksTheChest() {
        bot.container = (call, op, chest, asked) -> {
            if (!com.vulpine.mcb.core.world.BlockState.isAir(rig.world.state(chest.offset(0, 1, 0)))) {
                call.handle().fail("cannot_open", "something on the lid");
            } else {
                bot.moveAsked(call, op, chest, asked);
            }
        };
    }

    @Test
    void aTableOnTheChestIsBrokenAndReplacedBeforeTheWithdrawIsRetried() {
        rig.known(NEAR, PLANKS, 100);
        Cell lid = NEAR.offset(0, 1, 0);
        Cell elsewhere = new Cell(12, 64, 3);
        rig.world.set(lid, TABLE);
        rig.spotsAt(elsewhere);
        lidBlocksTheChest();
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR), at(ContainerOp.WITHDRAW, NEAR)), bot.ops());
        assertEquals(1, bot.calls("breakBlock").size());
        assertEquals(lid, bot.calls("breakBlock").getFirst().args().getFirst());
        assertEquals(List.of(elsewhere, TABLE), bot.calls("placeBlock").getFirst().args());
        assertEquals("minecraft:air", rig.world.state(lid));
        assertEquals(TABLE, rig.world.state(elsewhere));
        assertEquals(64, bot.count(PLANKS));
        assertEquals(0, bot.count(TABLE), "the table was put down again, not kept");
    }

    /** Live base, January 1: 118 walks in an hour to two boxes with a tower standing on their lids. */
    @Test
    void scaffoldingOnTheLidIsTakenOffAndKept() {
        rig.known(NEAR, PLANKS, 100);
        Cell lid = NEAR.offset(0, 1, 0);
        rig.world.set(lid, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
        rig.spotsAt(new Cell(12, 64, 3));
        lidBlocksTheChest();

        assertEquals(Status.DONE, clock.run(fetch(PLANKS, 64)));

        assertEquals(lid, bot.calls("breakBlock").getFirst().args().getFirst());
        assertEquals(0, bot.calls("placeBlock").size());
        assertEquals(64, bot.count(PLANKS));
    }

    @Test
    void theTableTheJobKnowsIsNotedWhereItWasPutDown() {
        rig.known(NEAR, PLANKS, 100);
        Cell lid = NEAR.offset(0, 1, 0);
        Cell elsewhere = new Cell(12, 64, 3);
        rig.world.set(lid, TABLE);
        rig.ledger.noteStation(com.vulpine.mcb.core.item.Recipe.Station.CRAFTING_TABLE, lid);
        rig.spotsAt(elsewhere);
        lidBlocksTheChest();

        assertEquals(Status.DONE, clock.run(fetch(PLANKS, 64)));

        assertEquals(java.util.Optional.of(elsewhere), rig.ledger.station(com.vulpine.mcb.core.item.Recipe.Station.CRAFTING_TABLE));
    }

    @Test
    void withNoFreeSpotTheBlockStaysInHandAndTheChestIsStillOpened() {
        rig.known(NEAR, PLANKS, 100);
        rig.world.set(NEAR.offset(0, 1, 0), TABLE);
        lidBlocksTheChest();
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertTrue(bot.calls("placeBlock").isEmpty());
        assertEquals(1, bot.count(TABLE));
        assertEquals(64, bot.count(PLANKS));
    }

    @Test
    void aSpotThatCannotBeWalkedToIsWrittenOffAndAnotherTried() {
        rig.known(NEAR, PLANKS, 100);
        Cell bad = new Cell(12, 64, 3);
        Cell good = new Cell(12, 64, 5);
        rig.world.set(NEAR.offset(0, 1, 0), TABLE);
        rig.spotsAt(bad, good);
        bot.unreachable.add(bad);
        lidBlocksTheChest();

        assertEquals(Status.DONE, clock.run(fetch(PLANKS, 64)));

        assertEquals(TABLE, rig.world.state(good));
        assertEquals("minecraft:air", rig.world.state(bad));
    }

    @Test
    void aBlockOnTheLidThatMustNotBeTouchedEndsTheFetchWithTheNamedReason() {
        rig.known(NEAR, PLANKS, 100);
        Cell lid = NEAR.offset(0, 1, 0);
        rig.world.set(lid, TABLE);
        rig.ledger.protect(lid::equals);
        lidBlocksTheChest();
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.FAILED, clock.run(f));

        assertEquals("cannot_open", f.reason());
        assertTrue(bot.calls("breakBlock").isEmpty());
    }

    @Test
    void aChestThatWillNotOpenWithNothingOnItsLidEndsWithTheNamedReason() {
        rig.known(NEAR, PLANKS, 100);
        bot.refusals.add("cannot_open");
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.FAILED, clock.run(f));

        assertEquals("cannot_open", f.reason());
        assertTrue(bot.calls("breakBlock").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"no_line_of_sight", "out_of_reach"})
    void aChestRefusedNoLineOfSightIsOpenedFromAnotherStance(String reason) {
        rig.known(NEAR, PLANKS, 100);
        bot.standsAside = true;
        bot.refusals.add(reason);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.DONE, clock.run(f));

        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR), at(ContainerOp.WITHDRAW, NEAR)), bot.ops());
        var walks = bot.calls("goTo");
        assertEquals(2, walks.size());
        var first = ((com.vulpine.mcb.core.body.Goal.Reach) walks.get(0).args().getFirst());
        var second = ((com.vulpine.mcb.core.body.Goal.Reach) walks.get(1).args().getFirst());
        assertTrue(first.avoid().isEmpty());
        assertEquals(Set.of(NEAR.offset(-1, 0, 0)), second.avoid(), "the stance that failed is not asked for again");
        assertEquals(64, bot.count(PLANKS));
    }

    @ParameterizedTest
    @ValueSource(strings = {"no_line_of_sight", "out_of_reach"})
    void aChestSeenFromNoStanceEndsWithTheNamedReason(String reason) {
        rig.known(NEAR, PLANKS, 100);
        bot.standsAside = true;
        for (int i = 0; i < 20; i++) bot.refusals.add(reason);
        Fetch f = fetch(PLANKS, 64);

        assertEquals(Status.FAILED, clock.run(f));

        assertEquals(reason, f.reason());
        assertEquals(0, bot.count(PLANKS));
    }

    @Test
    void aStowRefusedFromOneStanceDepositsFromAnother() {
        rig.known(NEAR);
        bot.standsAside = true;
        bot.refusals.add("no_line_of_sight");
        bot.give(ANDESITE, 10);
        Stow s = rig.ledger.stow(bot.body);

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(10, rig.count(NEAR, ANDESITE));
        assertEquals(map(ANDESITE, 10), s.stowed());
    }

    @Test
    void aStowIntoAChestWithATableOnItBreaksItAndDeposits() {
        rig.known(NEAR);
        rig.world.set(NEAR.offset(0, 1, 0), TABLE);
        rig.spotsAt(new Cell(12, 64, 3));
        lidBlocksTheChest();
        bot.give(ANDESITE, 10);
        Stow s = rig.ledger.stow(bot.body);

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(10, rig.count(NEAR, ANDESITE));
        assertEquals(TABLE, rig.world.state(new Cell(12, 64, 3)));
    }

    // ---- stow ----

    @Test
    void stowSkipsAChestItCannotWalkTo() {
        rig.known(NEAR);
        rig.known(MID);
        bot.unreachable.add(NEAR);
        bot.give(ANDESITE, 10);
        Stow s = rig.ledger.stow(bot.body);

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(10, rig.count(MID, ANDESITE));
        assertEquals(map(ANDESITE, 10), s.stowed());
    }

    @Test
    void stowCountsWhatAPartialDepositMovedBeforeTheChestWasFull() {
        // The ledger saw NEAR empty; a human then filled 24 of its 27 slots. The body's deposit
        // moves the 3 slots that fit and fails container_full, as the live body does.
        rig.known(NEAR);
        rig.put(NEAR, "minecraft:cobblestone", 64 * 24);
        bot.give(ANDESITE, 64 * 5);
        bot.container = (call, op, chest, asked) -> {
            if (op == ContainerOp.DEPOSIT) bot.depositPart(call, chest, ANDESITE, 64 * 3, "container_full");
            else bot.moveAsked(call, op, chest, asked);
        };
        Stow s = rig.ledger.stow(bot.body);

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(64 * 3, rig.count(NEAR, ANDESITE));
        assertEquals(64 * 2, bot.count(ANDESITE));
        assertEquals(map(ANDESITE, 64 * 3), s.stowed());
    }

    // ---- two chests joined ----

    /** Half of a joined chest the ledger saw 30 of 54 slots used in. */
    private void joined(Cell half) {
        rig.known(half);
        rig.world.set(half, "minecraft:chest[facing=north,type=left,waterlogged=false]");
        rig.ledger.observe(half, map(COBBLE, 64 * 30), 0, "earlier");
        bot.container = (call, op, chest, asked) -> {
            if (op == ContainerOp.DEPOSIT) asked.forEach((item, n) -> bot.give(item, -n));
            if (op == ContainerOp.WITHDRAW) asked.forEach(bot::give);
            call.handle().done("", map(COBBLE, 64 * 30));
        };
    }

    @Test
    void aJoinedChestWithRoomTakesTheLeftovers() {
        joined(NEAR);
        bot.give(ANDESITE, 64 * 24);

        Stow s = rig.ledger.stow(bot.body);
        assertEquals(Status.DONE, clock.run(s));

        assertEquals(map(ANDESITE, 64 * 24), s.stowed());
        assertEquals(List.of(at(ContainerOp.DEPOSIT, NEAR)), bot.ops());
    }

    @Test
    void roomForALoadIsMadeInAJoinedChest() {
        joined(NEAR);
        rig.known(MID, PLANKS, 64 * 20);
        bot.give(ANDESITE, 64 * 24);

        assertEquals(Status.DONE, clock.run(fetch(PLANKS, 64 * 20)));

        assertEquals(List.of(at(ContainerOp.DEPOSIT, NEAR), at(ContainerOp.WITHDRAW, MID)), bot.ops());
    }

    // ---- broken double chest mid-walk (P24) ----

    @Test
    void breakingTheSurvivingWalkTargetPartnerMidWalkCausesPeekFirstAndWithdrawsTrueContents() {
        Cell left = new Cell(10, 64, 0), right = new Cell(11, 64, 0);
        rig.world.set(left, "minecraft:chest[facing=north,type=left,waterlogged=false]");
        rig.world.set(right, "minecraft:chest[facing=north,type=right,waterlogged=false]");
        rig.ledger.addContainer(left);
        rig.ledger.observe(left, map(PLANKS, 64), 0, "earlier");
        bot.walkTicks = 10;
        Map<String, Integer> liveRight = new java.util.HashMap<>(map(PLANKS, 10));
        bot.container = (call, op, chest, asked) -> {
            assertEquals(left, chest);
            if (op == ContainerOp.PEEK) {
                call.handle().done("", liveRight);
            } else if (op == ContainerOp.WITHDRAW) {
                int take = Math.min(asked.getOrDefault(PLANKS, 0), liveRight.getOrDefault(PLANKS, 0));
                if (take < asked.getOrDefault(PLANKS, 0)) {
                    call.handle().fail("missing_item", "");
                } else {
                    liveRight.computeIfPresent(PLANKS, (k, n) -> n > take ? n - take : null);
                    bot.give(PLANKS, take);
                    call.handle().done("", liveRight);
                }
            }
        };
        Fetch f = fetch(PLANKS, 32);
        // Break the right half while bot walks to the kept key (left), leaving left as single with only 10 planks
        Status[] end = clock.run(500, t -> {
            if (t == 3) {
                rig.world.set(right, "minecraft:air");
                rig.world.set(left, "minecraft:chest[facing=north,type=single,waterlogged=false]");
            }
        }, f);
        assertEquals(Status.DONE, end[0]);
        assertEquals(10, bot.count(PLANKS));
        assertEquals(List.of(at(ContainerOp.PEEK, left), at(ContainerOp.WITHDRAW, left)), bot.ops());
        assertEquals(2, bot.calls("goTo").size(), "re-reads on arrival instead of bouncing EMPTY before PEEK");
        assertTrue(rig.ledger.reservations(clock.tick()).isEmpty());
    }

    @Test
    void breakingTheKeptSmallerHalfMidWalkSwitchesToStandingHalfReReadsAndLeaksNoReservation() {
        Cell left = new Cell(10, 64, 0), right = new Cell(11, 64, 0);
        rig.world.set(left, "minecraft:chest[facing=north,type=left,waterlogged=false]");
        rig.world.set(right, "minecraft:chest[facing=north,type=right,waterlogged=false]");
        rig.ledger.addContainer(left);
        rig.ledger.observe(left, map(PLANKS, 64), 0, "earlier");
        bot.walkTicks = 10;
        Map<String, Integer> liveRight = new java.util.HashMap<>(map(PLANKS, 12));
        bot.container = (call, op, chest, asked) -> {
            if (chest.equals(left)) {
                call.handle().fail("not_a_container", "");
                return;
            }
            if (op == ContainerOp.PEEK) {
                call.handle().done("", liveRight);
            } else if (op == ContainerOp.WITHDRAW) {
                int take = Math.min(asked.getOrDefault(PLANKS, 0), liveRight.getOrDefault(PLANKS, 0));
                liveRight.computeIfPresent(PLANKS, (k, n) -> n > take ? n - take : null);
                bot.give(PLANKS, take);
                call.handle().done("", liveRight);
            }
        };
        Fetch f = fetch(PLANKS, 32);
        Status[] end = clock.run(500, t -> {
            if (t == 3) {
                rig.world.set(left, "minecraft:air");
                rig.world.set(right, "minecraft:chest[facing=north,type=single,waterlogged=false]");
            }
        }, f);
        assertEquals(Status.DONE, end[0]);
        assertEquals(12, bot.count(PLANKS));
        assertEquals(List.of(at(ContainerOp.PEEK, right), at(ContainerOp.WITHDRAW, right)), bot.ops());
        assertTrue(rig.ledger.reservations(clock.tick()).isEmpty());
    }

    // ---- wrapUp (P4 / P4b) ----

    @Test
    void wrapUpWhileWalkingCancelsWalkReleasesReservationsAndReportsNoShortfall() {
        rig.known(NEAR, PLANKS, 100);
        bot.walkTicks = 20;
        Fetch f = fetch(PLANKS, 64);
        assertEquals(Status.RUNNING, f.tick(1));
        assertTrue(f.walking());
        assertEquals(1, rig.ledger.reservations(1).size());

        f.wrapUp();

        assertTrue(f.wrappedUp());
        assertEquals(Status.DONE, f.tick(2));
        assertFalse(bot.body.busy());
        assertTrue(rig.ledger.reservations(2).isEmpty());
        assertTrue(rig.ledger.shortfall().isEmpty());
        assertTrue(f.result().got().isEmpty());
    }

    @Test
    void wrapUpWhilePuttingLidDownFinishesPutDownThenStopsWithoutOpeningChest() {
        rig.known(NEAR, PLANKS, 100);
        Cell lid = NEAR.offset(0, 1, 0);
        Cell elsewhere = new Cell(12, 64, 3);
        rig.world.set(lid, TABLE);
        rig.spotsAt(elsewhere);
        lidBlocksTheChest();
        bot.walkTicks = 3;
        Fetch f = fetch(PLANKS, 64);
        boolean[] wrapped = {false};
        // Run until the bot has broken the lid and is walking to put it down (PUT_WALK)
        for (int i = 0; i < 100 && !wrapped[0]; i++) {
            clock.once(tick -> {
                if (bot.count(TABLE) > 0 && bot.body.busy()) {
                    f.wrapUp();
                    assertFalse(f.wrappedUp(), "waits for lid put-down to finish before stopping");
                    wrapped[0] = true;
                }
            }, f);
        }
        assertTrue(wrapped[0], "bot entered PUT_WALK with lid block in hand");
        assertFalse(f.wrappedUp(), "still putting down lid block");
        assertEquals(Status.DONE, clock.run(f));
        assertTrue(f.wrappedUp());
        assertEquals(TABLE, rig.world.state(elsewhere), "lid block was placed cleanly");
        assertEquals(0, bot.count(PLANKS), "did not walk back to open chest");
        assertEquals(List.of(at(ContainerOp.WITHDRAW, NEAR)), bot.ops());
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    @Test
    void wrapUpMidMultiChestTripKeepsItemsFromFirstChest() {
        rig.known(NEAR, PLANKS, 20);
        rig.known(FAR, PLANKS, 100);
        bot.walkTicks = 10;
        Fetch f = fetch(PLANKS, 64);
        boolean[] wrapped = {false};
        for (int i = 0; i < 200 && !wrapped[0]; i++) {
            clock.once(tick -> {
                if (bot.count(PLANKS) == 20 && f.walking()) {
                    f.wrapUp();
                    wrapped[0] = true;
                }
            }, f);
        }
        assertTrue(wrapped[0]);
        assertTrue(f.wrappedUp());
        assertEquals(Status.DONE, f.tick(clock.tick()));
        assertEquals(map(PLANKS, 20), f.result().got());
        assertTrue(rig.ledger.reservations(clock.tick()).isEmpty());
        assertTrue(rig.ledger.shortfall().isEmpty());
    }

    // ---- peek (P20 / P20b) ----

    @Test
    void peekObservesUnreadChestAndClearsDoubleChestOtherHalfLidBlocker() {
        Cell left = new Cell(10, 64, 0), right = new Cell(11, 64, 0);
        rig.world.set(left, "minecraft:chest[facing=north,type=left,waterlogged=false]");
        rig.world.set(right, "minecraft:chest[facing=north,type=right,waterlogged=false]");
        rig.world.container(left).orElseThrow().add(PLANKS, 16);
        Cell otherLid = right.offset(0, 1, 0);
        rig.world.set(otherLid, "minecraft:dirt");
        rig.ledger.addContainer(left);
        bot.container = (call, op, chest, asked) -> {
            if (!com.vulpine.mcb.core.world.BlockState.isAir(rig.world.state(otherLid))) {
                call.handle().fail("cannot_open", "other half blocked");
            } else {
                bot.moveAsked(call, op, chest, asked);
            }
        };

        Peek p = rig.ledger.peek(bot.body, left);
        assertEquals(Status.DONE, clock.run(p));
        assertFalse(p.unreachable());
        assertTrue(p.othersCells().isEmpty());
        assertEquals("minecraft:air", rig.world.state(otherLid));
        var box = rig.ledger.container(left).orElseThrow();
        assertTrue(box.known());
        assertEquals(map(PLANKS, 16), box.contents());
    }

    @Test
    void peekDistinguishesGoneOthersAndGenuineUnreachable() {
        Cell ghost = new Cell(5, 64, 0);
        rig.world.set(ghost, "minecraft:chest");
        rig.ledger.addContainer(ghost);
        bot.container = (call, op, chest, asked) -> call.handle().fail("not_a_container", "");
        Peek gone = rig.ledger.peek(bot.body, ghost);
        assertEquals(Status.FAILED, clock.run(gone));
        assertEquals("not_a_container", gone.reason());
        assertFalse(gone.unreachable());
        assertTrue(rig.ledger.container(ghost).isEmpty());

        Cell behind = new Cell(8, 64, 0);
        rig.unknown(NEAR);
        bot.behindOthers.put(NEAR, Set.of(behind));
        Peek wait = rig.ledger.peek(bot.body, NEAR);
        assertEquals(Status.FAILED, clock.run(wait));
        assertFalse(wait.unreachable());
        assertEquals(Set.of(behind), wait.othersCells());

        rig.unknown(FAR);
        bot.unreachable.add(FAR);
        Peek noWay = rig.ledger.peek(bot.body, FAR);
        assertEquals(Status.FAILED, clock.run(noWay));
        assertEquals("unreachable", noWay.reason());
        assertTrue(noWay.unreachable());
    }
}
