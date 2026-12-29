package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** A body ends only when its work is done, cannot be had, or brings nothing in. */
class ProgressTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);

    private void fill() {
        bot.maxSlots = 3;
        bot.give("minecraft:rotten_flesh", 64).give("minecraft:gravel", 64).give("minecraft:andesite", 64);
    }

    @Test
    void breakingWithoutEverGainingIsAStall() {
        bot.regrow = true;
        rig.put(3, 64, 0, LOG).put(-3, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1))).run(8000);
        assertEquals("stalled", rig.stop());
        assertEquals(0, rig.hub.claims().size());
    }

    @Test
    void aBodyThatNeverMovesIsAStall() {
        bot.planTicks = 1_000_000;
        rig.put(6, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1))).run(6000);
        assertEquals("stalled", rig.stop());
        assertEquals(0, rig.hub.claims().size());
        assertFalse(bot.busy());
    }

    @Test
    void aWalkThatDigsWhereItStandsIsNotAStall() {
        bot.planTicks = 1500;
        bot.digTicks = 150;
        rig.put(6, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1)));
        assertEquals("done", rig.run(6000).stop());
        assertEquals(Map.of(), rig.metrics("bot").get("failed"));
    }

    @Test
    void aWalkThatAdvancesIsNotAStall() {
        rig.put(0, 64, 14, LOG);
        bot.unreachable.add(new Cell(0, 64, 0));
        var far = rig.body("far", -2000, 0);
        rig.bodies.remove("bot");
        rig.start(Map.of("want", Map.of(LOG, 1), "home", List.of(-2000, 64, 0), "vision_radius", 64));
        rig.put(-1940, 64, 0, LOG);
        assertEquals("done", rig.run(600).stop());
        assertEquals(1, far.count(LOG));
    }

    @Test
    void aFullInventoryIsDeclared() {
        fill();
        rig.put(3, 64, 0, LOG).put(5, 64, 0, LOG).put(7, 64, 0, LOG).put(9, 64, 0, LOG)
            .start(Map.of("want", Map.of(LOG, 2))).run(3000);
        assertEquals("missing", rig.stop());
        assertEquals(List.of(Map.of("item", LOG, "reason", "inventory_full")), rig.missing());
        assertTrue(bot.asked("break") <= 1, bot.log.toString());
    }

    @Test
    void aFullBodyStowsWhatTheJobDoesNotWant() {
        fill();
        rig.put(3, 64, 0, LOG).chest(-3, 64, 0, Map.of()).start(Map.of("want", Map.of(LOG, 1)));
        assertEquals("done", rig.run(600).stop());
        assertTrue(rig.chests.get(new Cell(-3, 64, 0)).containsKey("minecraft:gravel"));
    }

    @Test
    void aFullBodyPlacesTheChestItHolds() {
        fill();
        bot.maxSlots = 4;
        bot.give(CHEST, 1);
        rig.put(3, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1)));
        assertEquals("done", rig.run(600).stop());
        assertEquals(1, rig.placed(CHEST));
    }

    /** A full body, with what it brought along and a stack of what it dug on the way. */
    private void dugItselfFull(Map<String, Object> more) {
        bot.maxSlots = 3;
        bot.give("minecraft:rotten_flesh", 64).give("minecraft:gravel", 60);
        var payload = new java.util.LinkedHashMap<String, Object>(Map.of("want", Map.of(LOG, 1)));
        payload.putAll(more);
        rig.put(3, 64, 0, LOG).start(payload);
        bot.give("minecraft:gravel", 4).give("minecraft:andesite", 64);
    }

    @Test
    void withoutAChestAFullBodyThrowsAwayWhatItDugOnTheWay() {
        dugItselfFull(Map.of());
        assertEquals("done", rig.run(600).stop());
        assertEquals(1, bot.asked("drop"), bot.log.toString());
        assertTrue(bot.log.stream().anyMatch(line -> line.startsWith("drop {minecraft:andesite=64}")), bot.log.toString());
        assertEquals(64, bot.count("minecraft:rotten_flesh"), "brought along");
        assertEquals(64, bot.count("minecraft:gravel"), "throwing four of it makes no room");
    }

    /**
     * The log is cut with a slot free, and the walk to where it fell fills that slot with what it dug: the body throws
     * that away and then picks the log up, as a player does, instead of walking up to a drop it has no room for.
     */
    @Test
    void aDropThereIsNoRoomForIsMadeRoomForNotWalkedTo() {
        bot.maxSlots = 3;
        bot.throwDrops = 3;
        bot.give("minecraft:rotten_flesh", 64).give("minecraft:gravel", 64);
        rig.put(3, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1)));
        rig.until(() -> !rig.drops.isEmpty());
        bot.give("minecraft:andesite", 64);
        int full = bot.log.size();
        assertEquals("done", rig.run(600).stop(), bot.log.toString());
        assertEquals(1, bot.count(LOG));
        var after = bot.log.subList(full, bot.log.size());
        int thrown = after.indexOf(after.stream().filter(line -> line.startsWith("drop {minecraft:andesite=64}")).findFirst()
            .orElseThrow(() -> new AssertionError(bot.log.toString())));
        assertTrue(after.subList(0, thrown).stream().noneMatch(line -> line.startsWith("goTo")), bot.log.toString());
        assertEquals(64, bot.count("minecraft:gravel"), "brought along");
    }

    @Test
    void whatIsToBeKeptIsNotThrownAway() {
        dugItselfFull(Map.of("keep", List.of("andesite")));
        rig.run(3000);
        assertEquals(List.of(Map.of("item", LOG, "reason", "inventory_full")), rig.missing());
        assertEquals(0, bot.asked("drop"), bot.log.toString());
    }

    @Test
    void whatAnotherBodyIsAfterIsNotThrownAway() {
        rig.body("other", 4, 4);
        dugItselfFull(Map.of("want", Map.of(LOG, 2, "minecraft:andesite", 65)));
        rig.put(5, 64, 0, LOG).put(8, 64, 8, "minecraft:andesite").run(3000);
        assertEquals(0, bot.asked("drop"), bot.log.toString());
    }

    @Test
    void whereThereIsNoRoomToThrowItGoesToWhereThereIs() {
        for (int y = 64; y <= 65; y++) {
            for (int i = -1; i <= 1; i++) rig.put(i, y, 1, "minecraft:bedrock").put(i, y, -1, "minecraft:bedrock");
            rig.put(-1, y, 0, "minecraft:bedrock").put(1, y, 0, "minecraft:bedrock");
        }
        dugItselfFull(Map.of());
        assertEquals("done", rig.run(600).stop(), bot.log.toString());
        int thrown = bot.log.indexOf(bot.log.stream().filter(line -> line.startsWith("drop")).findFirst().orElseThrow());
        assertTrue(bot.log.subList(0, thrown).stream().anyMatch(line -> line.startsWith("goTo")), bot.log.toString());
    }

    @Test
    void theLogsItCarriesForToolsAreNeverStowed() {
        bot.maxSlots = 5;
        bot.give("minecraft:stone_pickaxe", 1).give(TABLE, 1).give(LOG, 20).give("minecraft:gravel", 64).give("minecraft:andesite", 64);
        rig.put(3, 64, 0, "minecraft:iron_ore").chest(-3, 64, 0, Map.of()).start(Map.of("want", Map.of(RAW, 1), "spare_pickaxes", 0));
        assertEquals("done", rig.run(600).stop());
        assertEquals(Map.of("minecraft:andesite", 64, "minecraft:gravel", 64, LOG, 4), rig.chests.get(new Cell(-3, 64, 0)));
    }

    @Test
    void toolsFoodAndKeptItemsAreNeverStowed() {
        bot.maxSlots = 4;
        bot.give("minecraft:apple", 64).give("minecraft:iron_axe", 1).give("minecraft:gravel", 64).give("minecraft:andesite", 64);
        rig.put(3, 64, 0, LOG).chest(-3, 64, 0, Map.of())
            .start(Map.of("want", Map.of(LOG, 1), "keep", List.of("gravel")));
        assertEquals("done", rig.run(600).stop());
        assertEquals(Map.of("minecraft:andesite", 64), rig.chests.get(new Cell(-3, 64, 0)));
    }

    @Test
    void oneUnfindableWantDoesNotEndTheOthers() {
        bot.give(PICKAXE, 1);
        rig.put(5, 64, 0, STONE).put(6, 64, 5, "minecraft:sand").start(Map.of("want", new java.util.LinkedHashMap<String, Object>(Map.of(LOG, 1)) {{
            put(COBBLE, 1);
            put("minecraft:sand", 1);
        }}, "explore_cap", 16)).run(4000);
        assertEquals("missing", rig.stop());
        assertEquals(1, bot.count(COBBLE));
        assertEquals(1, bot.count("minecraft:sand"));
        assertEquals(List.of(Map.of("item", LOG, "reason", "no_source_in_view")), rig.missing());
    }

    @Test
    void explorationFindsTheSecondItemAfterTheFirstWasSearchedOut() {
        bot.give(PICKAXE, 1);
        rig.put(-36, 64, 0, STONE).start(Map.of("want", Map.of(LOG, 1, COBBLE, 1), "explore_cap", 32, "vision_radius", 8)).run(12000);
        assertEquals("missing", rig.stop());
        assertEquals(Map.of(COBBLE, 1), rig.have());
        assertEquals(List.of(Map.of("item", LOG, "reason", "no_source_in_view")), rig.missing());
    }

    @Test
    void foodThatCannotBeHadIsLookedForAndThenGivenUpOnSoTheWantsAreDone() {
        bot.vitals = new Vitals(20, 20, 4, 0);
        // A search for game where there is none ends (every place looked from); the wants are then done.
        rig.put(3, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1), "explore_cap", 16));
        assertEquals("done", rig.run(20_000).stop());
        assertEquals(List.of(), rig.missing());
    }

    @Test
    void theBatchIsAskedAgainAfterADropWalk() {
        bot.throwDrops = -9;
        rig.put(2, 64, 0, LOG).put(3, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 2), "explore_cap", 0));
        assertEquals("done", rig.run(600).stop(), bot.log.toString());
    }

    @Test
    void searchCentresOnTheBodyThatWentDown() {
        bot.give("minecraft:stone_pickaxe", 1);
        rig.put(3, 22, 0, "minecraft:iron_ore").put(3, -18, 0, "minecraft:iron_ore")
            .start(Map.of("want", Map.of(RAW, 2), "spare_pickaxes", 0, "carry_logs", 0, "explore_cap", 8, "starter_tools", false));
        assertEquals("done", rig.run(3000).stop(), rig.missing() + bot.log.toString());
    }

    @Test
    void oneScanServesManyBlocks() {
        bot.give(PICKAXE, 1);
        for (int x = 3; x < 9; x++) for (int z = 0; z < 6; z++) rig.put(x, 64, z, STONE);
        // Without the small looks round for ore on the way: this counts the scans for the wanted work.
        rig.start(Map.of("want", Map.of(COBBLE, 30), "grab_ores", false));
        assertEquals("done", rig.run(3000).stop());
        assertTrue(rig.scans.size() <= 6, "scans " + rig.scans.size());
    }

    @Test
    void aFallingDropIsWaitedForNotWalkedTo() {
        bot.throwDrops = 3;
        bot.falling = true;
        rig.put(3, 64, 0, LOG).start(Map.of("want", Map.of(LOG, 1)));
        rig.until(() -> !(bot.asked("break") == 0));
        rig.until(() -> !(rig.drops.isEmpty()));
        String item = rig.drops.getFirst().uuid();
        rig.tick();
        for (int i = 0; i < 40; i++) {
            rig.drops.clear();
            rig.drops.add(new Drop(item, LOG, 1, 6.5, 65.9 - i * 0.04, 0.5, false));
            rig.tick();
            assertEquals(0, bot.asked("goTo"), bot.log.toString());
            assertEquals("drops_falling_or_spawning", rig.metrics("bot").get("state"));
        }
        rig.drops.clear();
        rig.drops.add(new Drop(item, LOG, 1, 6.5, 64, 0.5, true));
        assertEquals("done", rig.run(200).stop());
    }
}
