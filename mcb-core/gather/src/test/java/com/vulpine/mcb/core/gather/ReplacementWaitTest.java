package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimBody;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Work that waits for a worn tool's replacement does not start while the replacement cannot be made, on the simulator. */
class ReplacementWaitTest {
    private static final String COBBLE = "minecraft:cobblestone", DIAMOND = "minecraft:diamond",
        DIAMOND_ORE = "minecraft:diamond_ore", IRON_ORE = "minecraft:iron_ore",
        IRON_PICK = "minecraft:iron_pickaxe", STONE_PICK = "minecraft:stone_pickaxe",
        WOODEN_PICK = "minecraft:wooden_pickaxe", TABLE = "minecraft:crafting_table", LOG = "minecraft:oak_log";

    private static void wear(SimBody body, String tool, int durability, int left) {
        for (int i = 0; i < durability - left; i++) body.items().wear(tool);
    }

    /**
     * A body with an iron pickaxe of three uses, a table and logs, beside diamond ore. Once the furnace for its
     * replacement stands, those uses are enough for the replacement's iron, so the plan may spend them on that; and
     * walking digs with the fastest pickaxe carried. What holds is that none of them goes on a diamond.
     */
    private static Wilds diamonds() {
        var wilds = new Wilds();
        wilds.fill(4, Wilds.GROUND, 0, 7, Wilds.GROUND, 1, DIAMOND_ORE);
        var body = wilds.body("a", 0, 0, IRON_PICK, 1, TABLE, 1, LOG, 16);
        wear(body, IRON_PICK, 250, 3);
        return wilds;
    }

    /** A job for exactly these wants: no spare pickaxes and no logs to carry, which would be wants of their own. */
    private static Wilds only(Wilds wilds, Map<String, Object> wants) {
        return wilds.start(Map.of("want", wants, "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0));
    }

    @Test
    void diamondsAreNotMinedWithAWornPickaxeWhileItsReplacementsIronIsNowhere() {
        var wilds = diamonds();
        only(wilds, Map.of(DIAMOND, 6)).run(30_000).print("replacement iron nowhere");
        assertEquals(8, wilds.left(DIAMOND_ORE), wilds::report);
        assertTrue(!wilds.running(), wilds::report);
        assertTrue(String.valueOf(wilds.state().get("missing")).contains("raw_iron"), wilds::report);
    }

    @Test
    void otherWorkGoesOnWhileTheDiamondsWait() {
        var wilds = diamonds().tree(-6, 0, 5).tree(-6, 4, 5).tree(-10, 2, 5);
        only(wilds, Map.of(DIAMOND, 6, LOG, 24)).run(30_000).print("independent work");
        assertTrue(wilds.held(LOG) >= 24, wilds::report);
        assertEquals(8, wilds.left(DIAMOND_ORE), wilds::report);
        assertTrue(!wilds.running(), wilds::report);
    }

    @Test
    void theDiamondsAreMinedOnceTheIronIsFoundAndTheReplacementMade() {
        var wilds = diamonds();
        wilds.fill(56, Wilds.GROUND, 0, 58, Wilds.GROUND, 1, IRON_ORE);
        only(wilds, Map.of(DIAMOND, 6));
        wilds.until(() -> wilds.left(DIAMOND_ORE) < 8, 30_000);
        // The three ingots are smelted and gone again: they are the pickaxe.
        assertEquals(3, ((Number) wilds.metrics("a").get("smelted")).intValue(), wilds::report);
        assertEquals(0, wilds.held("minecraft:iron_ingot"), "a diamond was broken before the replacement: " + wilds.report());
        assertTrue(wilds.held(IRON_PICK) >= 1, wilds::report);
        wilds.run(30_000).print("iron found").done();
        assertTrue(wilds.held(DIAMOND) >= 6, wilds::report);
    }

    /** A body beside sixteen stone blocks laid on the surface. */
    private static Wilds stone() {
        var wilds = new Wilds();
        wilds.fill(3, Wilds.GROUND, 0, 6, Wilds.GROUND, 3, "minecraft:stone");
        return wilds;
    }

    /** How many of those sixteen still stand; the rock under the ground is not counted. */
    private static long standing(Wilds wilds) {
        return IntStream.rangeClosed(3, 6).boxed()
            .flatMap(x -> IntStream.rangeClosed(0, 3).mapToObj(z -> wilds.at(x, Wilds.GROUND, z)))
            .filter("minecraft:stone"::equals).count();
    }

    /** The share of cobble for the replacement is another pickaxe's, and there is no wood to make one. */
    @Test
    void theReplacementsShareIsNotMinedWithTheWornPickaxeWhileTheLesserOneCannotBeMade() {
        var wilds = stone();
        var body = wilds.body("a", 0, 0, STONE_PICK, 1, TABLE, 1);
        wear(body, STONE_PICK, 131, 1);
        only(wilds, Map.of(COBBLE, 20)).run(30_000).print("no wood for the lesser pickaxe");
        assertEquals(1, wilds.held(STONE_PICK), "the worn pickaxe was spared: " + wilds.report());
        assertEquals(16, standing(wilds), wilds::report);
        assertTrue(!wilds.running(), wilds::report);
        assertTrue(String.valueOf(wilds.state().get("missing")).contains("log"), wilds::report);
    }

    /**
     * The lesser pickaxe wears out under the share, sooner than planned: the task ends there and does not go on
     * with the worn one.
     */
    @Test
    void aLesserPickaxeThatBreaksUnderTheShareIsNotSucceededByTheWornOne() {
        var wilds = stone();
        var body = wilds.body("a", 0, 0, STONE_PICK, 1, WOODEN_PICK, 1, TABLE, 1);
        wear(body, STONE_PICK, 131, 1);
        only(wilds, Map.of(COBBLE, 20));
        wilds.until(() -> standing(wilds) < 16, 30_000);
        wear(body, WOODEN_PICK, 58, 1);
        wilds.run(30_000).print("lesser pickaxe breaks");
        assertEquals(0, wilds.held(WOODEN_PICK), wilds::report);
        assertEquals(1, wilds.held(STONE_PICK), "the worn pickaxe was spared: " + wilds.report());
        assertEquals(14, standing(wilds), wilds::report);
        assertTrue(!wilds.running(), wilds::report);
    }
}
