package com.vulpine.mcb.core.supply;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemFacts;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a body puts back of the kinds it is to carry, so that its load has room. */
class TripPlanTest {
    private static final String CONCRETE = "minecraft:gray_concrete", GLASS = "minecraft:glass", BEEF = "minecraft:cooked_beef", DIRT = "minecraft:sand";

    private static Map<String, Integer> over(Map<String, Integer> target, Map<String, Integer> held, int free) {
        return TripPlan.over(target, new Inventory(held, free), List.of(), 2, ItemFacts.vanilla());
    }

    /** 675 blocks in the bag, 8 of them to place, and no room for the glass (the live tower in the simulator, December 31). */
    @Test
    void whatIsFarMoreThanItNeedsMakesRoomForTheRest() {
        Map<String, Integer> back = over(Map.of(CONCRETE, 8, GLASS, 256), Map.of(CONCRETE, 675), 0);
        assertEquals(Map.of(CONCRETE, 675 - 5 * 64), back, "six stacks: four for the glass and the two that stay free");
    }

    @Test
    void nothingGoesBackWhileThereIsRoom() {
        assertEquals(Map.of(), over(Map.of(CONCRETE, 8, GLASS, 256), Map.of(CONCRETE, 675), 6));
    }

    @Test
    void whatItIsToCarryStaysHoweverFullTheBagIs() {
        assertEquals(Map.of(), over(Map.of(CONCRETE, 675, GLASS, 256), Map.of(CONCRETE, 675), 0));
    }

    /** What the target does not name goes first, and food never does. */
    @Test
    void theRestOfTheBagGoesFirst() {
        assertEquals(Map.of(), over(Map.of(CONCRETE, 8, GLASS, 256), Map.of(CONCRETE, 675, DIRT, 6 * 64), 0));
        assertEquals(Map.of(), over(Map.of(GLASS, 256), Map.of(BEEF, 640), 0));
    }

    /** Ten bags were full of the dirt of the hole they had dug, which is also what a body climbs on (the dome in the simulator, December 31). */
    @Test
    void dugGroundGoesBackButForWhatTheTargetNames() {
        String dirt = "minecraft:dirt";
        assertEquals(Map.of(dirt, 1503 - 18 * 64), over(Map.of(dirt, 128, GLASS, 256), Map.of(dirt, 1503), 0));
        assertEquals(Map.of(), over(Map.of(GLASS, 256), Map.of(dirt, 1503), 0), "unnamed it is to climb on");
    }
}
