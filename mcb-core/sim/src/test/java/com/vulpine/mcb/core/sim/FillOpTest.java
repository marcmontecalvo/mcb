package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Putting items into the slots of a block, slot by slot. */
class FillOpTest {
    private static final String STONE = T.STONE, DIRT = T.DIRT, COAL = "minecraft:coal", BOOK = "minecraft:book";
    private static final String TAG = STONE + "{\"minecraft:custom_name\":\"filter\"}";
    private static final Cell AT = c(2, 1, 0);

    private final Simulation sim = T.flat();

    private SimBody body(Object... items) {
        return sim.addBody("a", c(0, 1, 0), T.items(items));
    }

    private static void done(Action a, SlotItem... inside) {
        assertEquals(Action.Status.DONE, a.status(), a.reason() + " " + a.detail());
        assertEquals(Optional.of(List.of(inside)), a.inside());
    }

    private static void failed(Action a, String reason, SlotItem... inside) {
        assertEquals(reason, a.reason());
        assertEquals(Optional.of(List.of(inside)), a.inside());
    }

    @Test
    void eachItemGoesIntoItsOwnSlot() {
        sim.world().set(AT, "minecraft:hopper[enabled=true,facing=down]");
        SimBody b = body(STONE, 50, TAG, 4);
        List<SlotItem> filter = List.of(new SlotItem(0, STONE, 41), new SlotItem(1, TAG, 1), new SlotItem(2, TAG, 1), new SlotItem(4, TAG, 1));
        done(b.fill(AT, filter), filter.toArray(new SlotItem[0]));
        assertEquals(Map.of(STONE, 9, TAG, 1), b.items().contents());
        done(b.fill(AT, filter), filter.toArray(new SlotItem[0])); // again: nothing left to move
        assertEquals(Map.of(STONE, 9, TAG, 1), b.items().contents());
    }

    @Test
    void withNoSlotsItOnlyLooks() {
        sim.world().putContainer(AT, "minecraft:chest", Map.of(DIRT, 3));
        done(body(STONE, 5).fill(AT, List.of()), new SlotItem(0, DIRT, 3));
    }

    @Test
    void aSlotIsToppedUpAndWhatDoesNotBelongComesOut() {
        sim.world().putContainer(AT, "minecraft:chest", Map.of(DIRT, 3));
        SimBody b = body(STONE, 5, DIRT, 10);
        done(b.fill(AT, List.of(new SlotItem(0, DIRT, 8))), new SlotItem(0, DIRT, 8));
        assertEquals(5, b.items().count(DIRT));
        done(b.fill(AT, List.of(new SlotItem(0, STONE, 2))), new SlotItem(0, STONE, 2));
        assertEquals(13, b.items().count(DIRT));
        done(b.fill(AT, List.of(new SlotItem(0, STONE, 1))), new SlotItem(0, STONE, 2)); // more than asked for stays
    }

    @Test
    void whatIsMissingIsNamedAndTheOtherSlotsAreFilled() {
        sim.world().set(AT, "minecraft:barrel[facing=up,open=false]");
        SimBody b = body(STONE, 5);
        failed(b.fill(AT, List.of(new SlotItem(3, DIRT, 1), new SlotItem(5, STONE, 5))), "missing_item", new SlotItem(5, STONE, 5));
    }

    @Test
    void aFurnaceTakesItsInputAndItsFuel() {
        sim.world().set(AT, "minecraft:furnace[facing=west,lit=false]");
        SimBody b = body("minecraft:cobblestone", 8, COAL, 2);
        done(b.fill(AT, List.of(new SlotItem(0, "minecraft:cobblestone", 8), new SlotItem(1, COAL, 2))),
            new SlotItem(0, "minecraft:cobblestone", 8), new SlotItem(1, COAL, 2));
        assertTrue(b.items().contents().isEmpty());
        failed(b.fill(AT, List.of(new SlotItem(0, STONE, 1))), "missing_item",
            new SlotItem(0, "minecraft:cobblestone", 8), new SlotItem(1, COAL, 2));
    }

    @Test
    void booksGoOnAShelfFromItsFront() {
        sim.world().set(AT, "minecraft:chiseled_bookshelf[facing=west]");
        SimBody b = body(BOOK, 2);
        done(b.fill(AT, List.of(new SlotItem(0, BOOK, 1), new SlotItem(5, BOOK, 1))), new SlotItem(0, BOOK, 1), new SlotItem(5, BOOK, 1));
        assertEquals("true", BlockState.property(sim.world().state(AT), "slot_5_occupied"));
        assertEquals("false", BlockState.property(sim.world().state(AT), "slot_1_occupied"));
        Cell back = c(3, 1, 0);
        sim.world().set(AT, T.AIR);
        sim.world().set(back, "minecraft:chiseled_bookshelf[facing=east]");
        assertEquals("no_line_of_sight", b.fill(back, List.of(new SlotItem(0, BOOK, 1))).reason());
    }

    @Test
    void aBlockWithNoSlotsIsRefusedAndOneOutOfReachToo() {
        SimBody b = body(STONE, 1);
        assertEquals("not_a_container", b.fill(c(2, 0, 0), List.of()).reason());
        assertEquals(Optional.empty(), b.fill(c(2, 0, 0), List.of()).inside());
        sim.world().set(c(20, 1, 0), "minecraft:hopper");
        assertEquals("out_of_reach", b.fill(c(20, 1, 0), List.of()).reason());
        sim.world().set(AT, "minecraft:jukebox");
        assertEquals("not_a_container", b.fill(AT, List.of(new SlotItem(1, STONE, 1))).reason());
    }

    @Test
    void aChestUnderAFullBlockDoesNotOpen() {
        sim.world().putContainer(AT, "minecraft:chest", Map.of());
        sim.world().set(AT.offset(0, 1, 0), STONE);
        assertEquals("cannot_open", body(STONE, 1).fill(AT, List.of(new SlotItem(0, STONE, 1))).reason());
    }
}
