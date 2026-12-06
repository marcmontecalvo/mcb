package com.vulpine.mcb.core.supply;

import static com.vulpine.mcb.core.supply.Rig.ANDESITE;
import static com.vulpine.mcb.core.supply.Rig.MID;
import static com.vulpine.mcb.core.supply.Rig.NEAR;
import static com.vulpine.mcb.core.supply.Rig.PLANKS;
import static com.vulpine.mcb.core.supply.Rig.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.job.Task.Status;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StowTest {
    private static final String PICKAXE = "minecraft:iron_pickaxe";
    private static final String BREAD = "minecraft:bread";
    private static final String COBBLE = "minecraft:cobblestone";

    private Rig rig;
    private Seen a;
    private Ticker clock;

    @BeforeEach
    void setUp() {
        rig = new Rig();
        a = rig.body("a");
        clock = rig.ticker();
    }

    @Test
    void depositsJunkAndKeepsToolsFoodScaffoldingAndWhatTheJobNeeds() {
        rig.known(NEAR);
        a.give(ANDESITE, 200).give("minecraft:glass", 5).give(PICKAXE, 1).give(BREAD, 8)
            .give(ItemIds.SCAFFOLDING, 10).give(PLANKS, 20);
        rig.ledger.setNeed(map(PLANKS, 20));
        Stow s = rig.ledger.stow(a);

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(map(ANDESITE, 200, "minecraft:glass", 5), s.stowed());
        assertEquals(200, rig.count(NEAR, ANDESITE));
        assertEquals(0, a.count(ANDESITE));
        assertEquals(1, a.count(PICKAXE));
        assertEquals(8, a.count(BREAD));
        assertEquals(10, a.count(ItemIds.SCAFFOLDING));
        assertEquals(20, a.count(PLANKS));
        assertEquals(200, rig.ledger.container(NEAR).orElseThrow().contents().get(ANDESITE));
        assertTrue(rig.ledger.claims().keysOf("a", clock.tick()).isEmpty());
    }

    // ---- chest recovery, on a body that refuses as the live one does ----

    private static final String TABLE = "minecraft:crafting_table";

    /** A crafting table on the lid: the chest will not open until it is moved, as for a player. */
    @Test
    void aTableOnTheChestIsBrokenAndReplacedBeforeTheDepositIsRetried() {
        Scripted bot = rig.scripted("b");
        rig.known(NEAR);
        Cell lid = NEAR.offset(0, 1, 0);
        Cell elsewhere = new Cell(12, 64, 3);
        rig.world.set(lid, TABLE);
        rig.spotsAt(elsewhere);
        bot.container = (call, op, chest, asked) -> {
            if (!BlockState.isAir(rig.world.state(chest.offset(0, 1, 0)))) call.handle().fail("cannot_open", "lid");
            else bot.moveAsked(call, op, chest, asked);
        };
        bot.give(ANDESITE, 64);
        Stow s = rig.ledger.stow(bot.body);

        assertEquals(Status.DONE, bot.ticker().run(s));

        assertEquals(List.of("DEPOSIT@" + NEAR.text(), "DEPOSIT@" + NEAR.text()), bot.ops());
        assertEquals(lid, bot.calls("breakBlock").getFirst().args().getFirst());
        assertEquals(List.of(elsewhere, TABLE), bot.calls("placeBlock").getFirst().args());
        assertEquals(TABLE, rig.world.state(elsewhere));
        assertEquals(0, bot.count(TABLE), "the table was put down again, not kept");
        assertEquals(map(ANDESITE, 64), s.stowed());
        assertEquals(64, rig.count(NEAR, ANDESITE));
    }

    /** A stance the chest cannot be used from is left for another beside it; the same chest takes the load. */
    @ParameterizedTest
    @ValueSource(strings = {"no_line_of_sight", "out_of_reach"})
    void aChestRefusedFromOneStanceIsUsedFromAnother(String reason) {
        Scripted bot = rig.scripted("b");
        rig.known(NEAR);
        bot.standsAside = true;
        bot.refusals.add(reason);
        bot.give(ANDESITE, 64);
        Stow s = rig.ledger.stow(bot.body);

        assertEquals(Status.DONE, bot.ticker().run(s));

        assertEquals(List.of("DEPOSIT@" + NEAR.text(), "DEPOSIT@" + NEAR.text()), bot.ops());
        var walks = bot.calls("goTo");
        assertEquals(2, walks.size());
        assertEquals(Set.of(NEAR.offset(-1, 0, 0)), ((Goal.Reach) walks.get(1).args().getFirst()).avoid(),
            "the stance that failed is not asked for again");
        assertEquals(map(ANDESITE, 64), s.stowed());
    }

    @Test
    void dirtGoesOnlyWhenScaffoldingIsCarried() {
        rig.known(NEAR);
        a.give(ItemIds.DIRT, 50);
        assertEquals(Status.DONE, clock.run(rig.ledger.stow(a)));
        assertEquals(50, a.count(ItemIds.DIRT));
        assertTrue(a.calls().isEmpty());

        a.give(ItemIds.SCAFFOLDING, 10);
        Stow s = rig.ledger.stow(a);
        assertEquals(Status.DONE, clock.run(s));
        assertEquals(0, a.count(ItemIds.DIRT));
        assertEquals(50, rig.count(NEAR, ItemIds.DIRT));
        assertEquals(map(ItemIds.DIRT, 50), s.stowed());
    }

    @Test
    void movesOnToTheNextChestWhenOneIsFull() {
        rig.known(NEAR);
        rig.known(MID);
        rig.put(NEAR, COBBLE, 64 * 27); // filled behind the ledger's back
        a.give(ANDESITE, 100);
        Stow s = rig.ledger.stow(a);

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(List.of("DEPOSIT@" + NEAR.text(), "PEEK@" + NEAR.text(), "DEPOSIT@" + MID.text()), a.ops());
        assertEquals(100, rig.count(MID, ANDESITE));
        assertEquals(map(ANDESITE, 100), s.stowed());
        assertEquals(64 * 27, rig.ledger.container(NEAR).orElseThrow().contents().get(COBBLE));
    }

    @Test
    void prefersTheNearestChestThatHasRoomForAllOfIt() {
        rig.known(NEAR, COBBLE, 64 * 24); // 3 free slots
        rig.known(MID);
        a.give(ANDESITE, 64 * 5);

        assertEquals(Status.DONE, clock.run(rig.ledger.stow(a)));

        assertEquals(List.of("DEPOSIT@" + MID.text()), a.ops());
    }

    @Test
    void whenNoChestHasRoomForAllItFillsWhatItCanAndEndsDone() {
        rig.known(NEAR, COBBLE, 64 * 24); // 3 free slots
        rig.known(MID, COBBLE, 64 * 26); // 1 free slot
        a.give(ANDESITE, 64 * 5);
        Stow s = rig.ledger.stow(a);

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(64 * 4, s.stowed().get(ANDESITE));
        assertEquals(64, a.count(ANDESITE));
    }

    /** One chest, room for 3 of the 5 slots the body carries: it takes 3, the body keeps 2, nothing loops. */
    @Test
    void aChestWithRoomForOnlyPartOfTheLoadTakesThatPart() {
        rig.known(NEAR, COBBLE, 64 * 24); // 3 free slots
        a.give(ANDESITE, 64 * 5).give(PICKAXE, 1);
        Stow s = rig.ledger.stow(a);

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(map(ANDESITE, 64 * 3), s.stowed());
        assertEquals(64 * 3, rig.count(NEAR, ANDESITE));
        assertEquals(64 * 2, a.count(ANDESITE));
        assertEquals(1, a.count(PICKAXE));
        assertEquals(List.of("DEPOSIT@" + NEAR.text()), a.ops());
        assertTrue(a.calls("container").stream().allMatch(c -> c.result().status() == Action.Status.DONE));
        assertEquals(64 * 3, rig.ledger.container(NEAR).orElseThrow().contents().get(ANDESITE));
        assertTrue(rig.ledger.claims().keysOf("a", clock.tick()).isEmpty());
    }

    /** The same, but the ledger thought the chest was empty: the refusal is peeked and the part that fits goes in. */
    @Test
    void aStaleChestThatTakesOnlyPartOfTheLoadStillGetsThatPart() {
        rig.known(NEAR);
        rig.put(NEAR, COBBLE, 64 * 24); // filled behind the ledger's back: 3 slots left
        a.give(ANDESITE, 64 * 5);
        Stow s = rig.ledger.stow(a);

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(map(ANDESITE, 64 * 3), s.stowed());
        assertEquals(64 * 3, rig.count(NEAR, ANDESITE));
        assertEquals(64 * 2, a.count(ANDESITE));
    }

    @Test
    void aChestThatIsGoneIsForgottenAndTheNextOneUsed() {
        rig.known(NEAR);
        rig.known(MID);
        rig.remove(NEAR);
        a.give(ANDESITE, 10);

        assertEquals(Status.DONE, clock.run(rig.ledger.stow(a)));

        assertEquals(10, rig.count(MID, ANDESITE));
        assertTrue(rig.ledger.container(NEAR).isEmpty());
    }

    @Test
    void nothingToStowOrNowhereToPutItEndsDoneAtOnce() {
        a.give(PICKAXE, 1);
        Stow none = rig.ledger.stow(a);
        assertEquals(Status.DONE, none.tick(0));
        assertTrue(none.stowed().isEmpty());
        assertEquals("", none.reason());

        a.give(ANDESITE, 10);
        Stow nowhere = rig.ledger.stow(a);
        assertEquals(Status.DONE, nowhere.tick(1));
        assertTrue(nowhere.stowed().isEmpty());
        assertTrue(a.calls().isEmpty());
        assertEquals(Status.DONE, nowhere.tick(2));
    }

    @Test
    void namedItemsAreGivenEvenWhenTheJobNeedsThemAndOnlyThatMany() {
        rig.known(NEAR);
        rig.known(MID);
        rig.put(NEAR, COBBLE, 64 * 27); // filled behind the ledger's back: the rest of the gift goes to the next chest
        a.give(PLANKS, 20).give(ANDESITE, 50);
        rig.ledger.setNeed(map(PLANKS, 30));
        Stow s = rig.ledger.stow(a, map(PLANKS, 8, "minecraft:glass", 3)); // glass: not carried (any more)

        assertEquals(Status.DONE, clock.run(s));

        assertEquals(map(PLANKS, 8), s.stowed());
        assertEquals(12, a.count(PLANKS));
        assertEquals(50, a.count(ANDESITE));
        assertEquals(8, rig.count(MID, PLANKS));
    }

    @Test
    void namedItemsCanBeHandedOverThroughAnUnopenedChest() {
        rig.known(NEAR);
        rig.ledger.forget(NEAR);
        rig.ledger.addContainer(NEAR);
        a.give(PLANKS, 2);

        assertEquals(Status.DONE, clock.run(rig.ledger.stow(a, map(PLANKS, 2))));

        assertEquals(List.of("PEEK@" + NEAR.text(), "DEPOSIT@" + NEAR.text()), a.ops());
        assertEquals(2, rig.count(NEAR, PLANKS));
    }

    @Test
    void cancelFailsARunningStowAndStaysFailed() {
        rig.known(MID);
        a.give(ANDESITE, 10);
        Stow s = rig.ledger.stow(a);
        assertEquals(Status.RUNNING, s.tick(0));

        s.cancel();

        assertEquals(Status.FAILED, s.tick(1));
        assertEquals("cancelled", s.reason());
        s.cancel();
        assertEquals("cancelled", s.reason());
        assertEquals(10, a.count(ANDESITE));
    }
}
