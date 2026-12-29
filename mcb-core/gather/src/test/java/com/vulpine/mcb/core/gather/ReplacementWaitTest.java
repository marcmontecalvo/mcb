package com.vulpine.mcb.core.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimBody;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Work that waits for a worn tool's replacement does not start while the replacement cannot be made, on the simulator. */
class ReplacementWaitTest {
    private static final String COBBLE = "minecraft:cobblestone", DIAMOND = "minecraft:diamond",
        DIAMOND_ORE = "minecraft:diamond_ore", IRON_ORE = "minecraft:iron_ore",
        IRON_PICK = "minecraft:iron_pickaxe", STONE_PICK = "minecraft:stone_pickaxe",
        WOODEN_PICK = "minecraft:wooden_pickaxe", TABLE = "minecraft:crafting_table", LOG = "minecraft:oak_log",
        FURNACE = "minecraft:furnace", RAW_IRON = "minecraft:raw_iron", WOODEN_AXE = "minecraft:wooden_axe",
        REDSTONE = "minecraft:redstone", REDSTONE_ORE = "minecraft:redstone_ore";

    private static void wear(SimBody body, String tool, int durability, int left) {
        for (int i = 0; i < durability - left; i++) body.items().wear(tool);
    }

    /**
     * A body with an iron pickaxe of three uses beside diamond ore, with all that its replacement takes but the iron:
     * it digs nothing underground, where the walk back would be dug with whatever tool cuts fastest.
     */
    private static Wilds diamonds() {
        var wilds = new Wilds();
        wilds.fill(4, Wilds.GROUND, 0, 7, Wilds.GROUND, 1, DIAMOND_ORE);
        var body = wilds.body("a", 0, 0, IRON_PICK, 1, STONE_PICK, 1, TABLE, 1, FURNACE, 1, LOG, 16);
        wear(body, IRON_PICK, 250, 3);
        return wilds;
    }

    /** A job for exactly these wants: no spare pickaxes and no logs to carry, which would be wants of their own. */
    private static Wilds only(Wilds wilds, Map<String, Object> wants) {
        return wilds.start(Map.of("want", wants, "starter_tools", false, "spare_pickaxes", 0, "carry_logs", 0,
            "explore_cap", 16));
    }

    /** What the job reports missing for {@code item}, as rows. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> missing(Wilds wilds, String item) {
        return ((List<Map<String, Object>>) wilds.state().get("missing")).stream()
            .filter(row -> item.equals(row.get("item"))).toList();
    }

    /** The one row for the replacement's material, which says what it was wanted for. */
    private static void reportsNoIronForTheReplacement(Wilds wilds) {
        var rows = missing(wilds, RAW_IRON);
        assertEquals(1, rows.size(), wilds::report);
        assertEquals(IRON_PICK, rows.getFirst().get("replaces"), wilds::report);
        assertEquals("no_source_in_view", rows.getFirst().get("reason"), wilds::report);
    }

    /** Once the iron is known to be nowhere, the worn pickaxe is not saved for a replacement that never comes. */
    @Test
    void theWornPickaxeSpendsItsUsesOnTheDiamondsOnceItsReplacementsIronIsNowhere() {
        var wilds = diamonds();
        only(wilds, Map.of(DIAMOND, 6)).run(30_000).print("replacement iron nowhere");
        assertEquals(5, wilds.left(DIAMOND_ORE), wilds::report);
        assertEquals(3, wilds.held(DIAMOND), wilds::report);
        assertEquals(0, wilds.held(IRON_PICK), wilds::report);
        assertTrue(!wilds.running(), wilds::report);
        assertEquals(1, missing(wilds, DIAMOND).size(), wilds::report);
        reportsNoIronForTheReplacement(wilds);
    }

    /**
     * A redstone ore drops four or five, so the plan takes a block more than five ores for twenty and sees to a
     * replacement; five ores always make twenty.
     */
    @Test
    void theWornPickaxesUsesFinishTheWorkWhenItsReplacementsIronIsNowhere() {
        var wilds = new Wilds();
        wilds.fill(4, Wilds.GROUND, 0, 7, Wilds.GROUND, 1, REDSTONE_ORE);
        var body = wilds.body("a", 0, 0, IRON_PICK, 1, TABLE, 1, FURNACE, 1, LOG, 16);
        wear(body, IRON_PICK, 250, 5);
        only(wilds, Map.of(REDSTONE, 20)).run(30_000).print("worn uses finish the work").done();
        assertTrue(wilds.held(REDSTONE) >= 20, wilds::report);
        assertTrue(wilds.left(REDSTONE_ORE) >= 3, wilds::report);
        assertEquals(List.of(), missing(wilds, REDSTONE), wilds::report);
        reportsNoIronForTheReplacement(wilds);
    }

    @Test
    void otherWorkGoesOnWhileTheDiamondsWait() {
        var wilds = diamonds().tree(-6, 0, 5).tree(-6, 4, 5).tree(-10, 2, 5);
        only(wilds, Map.of(DIAMOND, 6, LOG, 24)).run(30_000).print("independent work");
        assertTrue(wilds.held(LOG) >= 24, wilds::report);
        assertEquals(5, wilds.left(DIAMOND_ORE), wilds::report);
        assertTrue(!wilds.running(), wilds::report);
    }

    @Test
    void theDiamondsAreMinedOnceTheIronIsFoundAndTheReplacementMade() {
        var wilds = diamonds();
        wilds.fill(42, 18, 0, 44, 18, 1, IRON_ORE); // out of sight from home and from right below it
        only(wilds, Map.of(DIAMOND, 6));
        wilds.until(() -> wilds.left(DIAMOND_ORE) < 8, 30_000);
        // The three ingots are smelted and gone again: they are the pickaxe.
        assertEquals(3, ((Number) wilds.metrics("a").get("smelted")).intValue(), wilds::report);
        assertEquals(0, wilds.held("minecraft:iron_ingot"), "a diamond was broken before the replacement: " + wilds.report());
        assertTrue(wilds.held(IRON_PICK) >= 1, wilds::report);
        wilds.run(30_000).print("iron found").done();
        assertTrue(wilds.held(DIAMOND) >= 6, wilds::report);
    }

    /** Ingots in the pack are the new pickaxe: it is made at once, no lesser one is, and the job gets both its wants. */
    @Test
    void ingotsInThePackMakeTheReplacementWithNoLesserPickaxe() {
        var wilds = new Wilds();
        wilds.fill(4, Wilds.GROUND, 0, 7, Wilds.GROUND, 1, DIAMOND_ORE).fill(4, Wilds.GROUND, -4, 7, Wilds.GROUND, -3, "minecraft:stone");
        var body = wilds.body("a", 0, 0, IRON_PICK, 1, TABLE, 1, LOG, 4, "minecraft:iron_ingot", 3);
        wear(body, IRON_PICK, 250, 3);
        only(wilds, Map.of(DIAMOND, 6, COBBLE, 5)).run(30_000).print("ingots in the pack").done();
        assertTrue(wilds.held(DIAMOND) >= 6 && wilds.held(COBBLE) >= 5, wilds::report);
        assertEquals(0, wilds.held(WOODEN_PICK) + wilds.held(STONE_PICK), wilds::report);
        assertEquals(0, wilds.held("minecraft:iron_ingot"), wilds::report);
    }

    /** With the wants met there is no work left for a new pickaxe: the job is done, and the next one makes it if it needs it. */
    @Test
    void aPickaxeThatBreaksOnTheLastBlockIsNotMadeAgain() {
        var wilds = stone();
        var body = wilds.body("a", 0, 0, STONE_PICK, 1, TABLE, 1, LOG, 4);
        wear(body, STONE_PICK, 131, 5);
        only(wilds, Map.of(COBBLE, 5)).run(30_000).print("breaks on the last block").done();
        assertEquals(5, wilds.held(COBBLE), wilds::report);
        assertEquals(0, wilds.held(STONE_PICK), wilds::report);
        assertEquals(List.of(), wilds.state().get("missing"), wilds::report);
    }

    /** A body beside sixteen stone blocks laid on the surface. */
    private static Wilds stone() {
        var wilds = new Wilds();
        wilds.fill(3, Wilds.GROUND, 0, 6, Wilds.GROUND, 3, "minecraft:stone");
        return wilds;
    }

    /** The share of cobble for the replacement is another pickaxe's, and there is no wood to make one. */
    @Test
    void theWornPickaxeMinesWhatItCanOnceThereIsNoWoodForTheLesserOne() {
        var wilds = stone();
        var body = wilds.body("a", 0, 0, STONE_PICK, 1, TABLE, 1);
        wear(body, STONE_PICK, 131, 1);
        only(wilds, Map.of(COBBLE, 20)).run(30_000).print("no wood for the lesser pickaxe");
        assertEquals(0, wilds.held(STONE_PICK), wilds::report);
        assertEquals(1, wilds.held(COBBLE), wilds::report);
        assertTrue(!wilds.running(), wilds::report);
        assertTrue(String.valueOf(wilds.state().get("missing")).contains("log"), wilds::report);
    }

    /**
     * The lesser pickaxe wears out under the share, sooner than planned: the worn one does not take over, since another
     * can be made, and keeps its use until the replacement is crafted. After that it may spend it (the owner's rule spares
     * it only until then), and the held cobble the job was asked for do not stand in for the replacement's.
     */
    @Test
    void aLesserPickaxeThatBreaksUnderTheShareIsNotSucceededByTheWornOne() {
        var wilds = stone().tree(-12, 0, 5);
        var body = wilds.body("a", 0, 0, STONE_PICK, 1, WOODEN_PICK, 1, TABLE, 1);
        wear(body, STONE_PICK, 131, 1);
        only(wilds, Map.of(COBBLE, 20));
        wilds.until(() -> wilds.held(COBBLE) > 0, 30_000);
        wear(body, WOODEN_PICK, 58, 1);
        wilds.until(() -> body.inventory().uses(STONE_PICK).stream().anyMatch(uses -> uses > 1), 30_000);
        assertTrue(body.inventory().uses(STONE_PICK).contains(1),
            "the worn pickaxe was used before its replacement was crafted: " + wilds.report());
        wilds.run(30_000).print("lesser pickaxe breaks").done();
        assertTrue(wilds.held(COBBLE) >= 20, wilds::report);
        assertTrue(body.inventory().uses(STONE_PICK).stream().anyMatch(uses -> uses > 1),
            "the replacement was not made: " + wilds.report());
    }

    /** The cobble the body has got out of the ground: what it holds and what still lies there. */
    private static int cobbleDug(Wilds wilds) {
        return wilds.held(COBBLE) + wilds.world.itemEntities().stream()
            .filter(drop -> COBBLE.equals(drop.item())).mapToInt(drop -> drop.count()).sum();
    }

    /** The same with the break placed inside the share, whenever the cobble is picked up. */
    @Test
    void theWornPickaxeKeepsItsUseWhenTheLesserOneBreaksMidShare() {
        var wilds = stone().tree(-12, 0, 5);
        var body = wilds.body("a", 0, 0, STONE_PICK, 1, WOODEN_PICK, 1, TABLE, 1);
        wear(body, STONE_PICK, 131, 1);
        only(wilds, Map.of(COBBLE, 20));
        // Its first dig is the share's first block: from here it has one more in it, of the two the share still takes.
        wilds.until(() -> body.inventory().uses(WOODEN_PICK).contains(58), 30_000);
        wear(body, WOODEN_PICK, 58, 1);
        wilds.until(() -> body.inventory().count(WOODEN_PICK) == 0, 30_000);
        assertTrue(cobbleDug(wilds) < 3, "the lesser pickaxe did not break under the share: " + wilds.report());
        wilds.until(() -> wilds.held(COBBLE) >= 3, 30_000);
        assertEquals(List.of(1), body.inventory().uses(STONE_PICK), "the worn pickaxe dug part of the share: " + wilds.report());
        wilds.run(30_000).print("lesser pickaxe breaks mid-share").done();
        assertTrue(wilds.held(COBBLE) >= 20, wilds::report);
        assertTrue(body.inventory().uses(STONE_PICK).contains(1), "the worn pickaxe was used though another could be made: " + wilds.report());
    }

    /** A worn axe whose replacement takes logs it cannot supply: they are broken by hand, which wears nothing. */
    @Test
    void theReplacementsLogsAreBrokenByHandNotWithTheWornAxe() {
        var wilds = new Wilds().tree(4, 0, 6).tree(4, 5, 6).tree(8, 2, 6).tree(8, 7, 6).tree(12, 0, 6).tree(12, 5, 6)
            .tree(16, 2, 6).tree(16, 7, 6);
        var body = wilds.body("a", 0, 0, WOODEN_AXE, 1, TABLE, 1);
        wear(body, WOODEN_AXE, 59, 1);
        only(wilds, Map.of(LOG, 40));
        wilds.until(() -> wilds.held(LOG) >= 3, 30_000);
        assertEquals(List.of(1), body.inventory().uses(WOODEN_AXE), "the worn axe was spared: " + wilds.report());
        wilds.run(30_000).print("replacement logs by hand").done();
        assertTrue(wilds.held(LOG) >= 40, wilds::report);
    }
}
