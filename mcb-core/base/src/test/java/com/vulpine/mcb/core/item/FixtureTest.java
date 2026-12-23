package com.vulpine.mcb.core.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FixtureTest {
    private static final Cell AT = new Cell(4, 65, 4);
    private static final String FRAME = "minecraft:item_frame", MAP = "minecraft:clock", HELMET = "minecraft:iron_helmet", BOOTS = "minecraft:iron_boots";
    private static final String CART = "minecraft:hopper_minecart", COAL = "minecraft:coal";

    private static Fixture frame(String item, int turns) {
        return new Fixture(FRAME, AT, "west", item, turns, null, 0, Map.of(), List.of());
    }

    private static Fixture stand(Map<String, String> worn) {
        return new Fixture(Fixture.STAND, AT, null, null, 0, null, 90, worn, List.of());
    }

    private static Fixture cart(SlotItem... slots) {
        return new Fixture(CART, AT, null, null, 0, null, 0, Map.of(), List.of(slots));
    }

    @Test
    void aFrameTakesItselfAndWhatGoesIn() {
        Fixture want = frame(MAP, 2);
        assertEquals(Map.of(FRAME, 1, MAP, 1), want.cost(null));
        assertEquals(Map.of(MAP, 1), want.cost(want.bare()));
        assertEquals(Map.of(MAP, 1), want.cost(frame(COAL, 0)));
        assertEquals(Map.of(), want.cost(frame(MAP, 0)));
        assertFalse(want.in(null));
        assertFalse(want.in(frame(MAP, 0)), "not turned yet");
        assertTrue(want.in(want));
        assertTrue(want.bare().in(frame(MAP, 3)), "an empty frame drawn: what somebody put in is theirs");
        assertEquals(1, frame(MAP, 9).turns());
    }

    @Test
    void aStandIsDressedPieceByPiece() {
        Fixture want = stand(Map.of("head", HELMET, "feet", BOOTS));
        assertEquals(Map.of(Fixture.STAND, 1, HELMET, 1, BOOTS, 1), want.cost(null));
        assertEquals(Map.of(BOOTS, 1), want.cost(stand(Map.of("head", HELMET))));
        assertTrue(want.in(want));
    }

    @Test
    void aPictureIsChanceAndNeverMissing() {
        Fixture want = new Fixture(Fixture.PAINTING, AT, "south", null, 0, "minecraft:orb", 0, Map.of(), List.of());
        Fixture other = new Fixture(Fixture.PAINTING, AT, "south", null, 0, "minecraft:pool", 0, Map.of(), List.of());
        assertTrue(want.in(other));
        assertTrue(want.otherPicture(other));
        assertFalse(want.otherPicture(want));
        assertFalse(want.otherPicture(null));
    }

    @Test
    void theBlockItIsOn() {
        Map.of("north", new Cell(4, 65, 5), "south", new Cell(4, 65, 3), "west", new Cell(5, 65, 4), "east", new Cell(3, 65, 4),
            "up", new Cell(4, 64, 4), "down", new Cell(4, 66, 4)).forEach((side, block) ->
            assertEquals(block, new Fixture(FRAME, AT, side, null, 0, null, 0, Map.of(), List.of()).support(), side));
        assertEquals(new Cell(4, 64, 4), stand(Map.of()).support());
        assertEquals(AT, cart().support(), "its rail is in its own cell");
        assertThrows(IllegalArgumentException.class, () -> new Fixture(FRAME, AT, "inward", null, 0, null, 0, Map.of(), List.of()).support());
    }

    @Test
    void whatTheStockHasGoesUpNow() {
        Fixture want = stand(Map.of("head", HELMET, "feet", BOOTS));
        Map<String, Integer> stock = Map.of(Fixture.STAND, 1, HELMET, 1);
        assertEquals(stand(Map.of("head", HELMET)), want.affordable(null, k -> stock.getOrDefault(k, 0), 9));
        assertNull(want.affordable(null, k -> 0, 9), "no stand, nothing to dress");
        assertEquals(want.bare(), want.affordable(want.bare(), k -> 0, 9));
        assertEquals(want, want.affordable(stand(Map.of("head", HELMET)), k -> k.equals(BOOTS) ? 1 : 0, 9), "what it wears already stays asked for");
        assertEquals(frame(null, 0), frame(MAP, 2).affordable(null, k -> k.equals(FRAME) ? 1 : 0, 9));
        assertEquals(frame(MAP, 2), frame(MAP, 2).affordable(frame(MAP, 0), k -> 0, 9), "only turning is left");
    }

    @Test
    void aCartIsFilledInLoadsTheStockHas() {
        SlotItem a = new SlotItem(0, COAL, 10), b = new SlotItem(1, COAL, 10), c = new SlotItem(2, MAP, 1);
        assertEquals(cart(a, c), cart(a, b, c).affordable(cart(), k -> k.equals(COAL) ? 15 : 1, 9));
        assertEquals(cart(a, b), cart(a, b, c).affordable(cart(a), k -> 64, 1));
        assertEquals(Map.of(COAL, 10, MAP, 1), cart(a, b, c).cost(cart(a)));
        assertTrue(cart(a).cart() && !cart(a).frame() && frame(null, 0).frame());
        assertEquals(new Cell(0, 0, 0), cart(a).at(new Cell(0, 0, 0)).cell());
    }
}
