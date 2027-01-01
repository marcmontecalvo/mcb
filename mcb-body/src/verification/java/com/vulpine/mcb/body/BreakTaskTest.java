package com.vulpine.mcb.body;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The entity-in-the-way rule of a break (run 20261111T135214868983Z: a sheep froze a break for 15 s). */
public final class BreakTaskTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    /** Held block counts in inventory order, one stack of each. */
    private static Map<String, Integer> held(String... ids) {
        var out = new LinkedHashMap<String, Integer>();
        for (String id : ids) out.put(id, 64);
        return out;
    }

    private static com.google.gson.JsonObject request(String json) {
        return com.google.gson.JsonParser.parseString(json).getAsJsonObject();
    }

    public static void main(String[] args) {
        // Hit points by distance; a mob covers the two nearest rays.
        var points = List.of(1.0, 2.0, 3.0);
        var mob = Set.of(1.0, 2.0);
        check(BreakTask.clearest(points, d -> d, mob::contains) == 3.0, "aims past the mob at the nearest clear point");
        check(BreakTask.clearest(points, d -> d, d -> false) == 1.0, "no entity: nearest point");
        check(BreakTask.clearest(points, d -> d, d -> true) == null, "every ray blocked: no point");

        // Every ray blocked every tick: the break holds the attack and fails fast, never at the 400-tick timeout.
        int blocked = 0, failedAt = -1;
        for (int tick = 1; tick <= BreakTask.TIMEOUT_TICKS && failedAt < 0; tick++) {
            try { blocked = BreakTask.blockedAfter(blocked, false); }
            catch (BodyActions.Fail fail) { check(fail.getMessage().equals("entity_in_way"), "reason"); failedAt = tick; }
        }
        check(failedAt == BreakTask.ENTITY_WAIT_TICKS + 1, "entity_in_way after the wait, got " + failedAt);

        // A clear ray lets the break go on but keeps the count: blocked ticks add up over the task.
        blocked = 0;
        for (int i = 0; i < BreakTask.ENTITY_WAIT_TICKS; i++) blocked = BreakTask.blockedAfter(blocked, false);
        check(BreakTask.blockedAfter(blocked, true) == BreakTask.ENTITY_WAIT_TICKS, "clear ray keeps the count");

        // A grazing sheep that crosses the ray one tick in three (each crossing aborts the dig): still
        // entity_in_way, after at most ENTITY_WAIT_TICKS held ticks, not the 400-tick timeout.
        blocked = 0; failedAt = -1;
        for (int tick = 1; tick <= BreakTask.TIMEOUT_TICKS && failedAt < 0; tick++) {
            try { blocked = BreakTask.blockedAfter(blocked, tick % 3 != 0); }
            catch (BodyActions.Fail fail) { failedAt = tick; }
        }
        check(failedAt == 3 * (BreakTask.ENTITY_WAIT_TICKS + 1), "flickering mob: entity_in_way, got " + failedAt);
        check(BreakTask.ENTITY_WAIT_TICKS <= 20, "held (still) ticks stay at or under 1 s");

        // Plug-the-leak material (a fluid flowed into the broken cell): cobblestone, dirt, then other solids,
        // each only beyond what the build still has to place (plug_keep).
        java.util.function.Predicate<String> solid = id -> !id.endsWith("torch") && !id.endsWith("_slab");
        check("minecraft:cobblestone".equals(LeakPlug.choose(
                held("minecraft:stone", "minecraft:dirt", "minecraft:cobblestone"), Map.of(), solid)),
                "cobblestone first");
        check("minecraft:dirt".equals(LeakPlug.choose(
                held("minecraft:stone", "minecraft:dirt"), Map.of(), solid)), "dirt second");
        check("minecraft:stone".equals(LeakPlug.choose(held("minecraft:torch", "minecraft:stone"), Map.of(), solid)),
                "other solid");
        check(LeakPlug.choose(Map.of(), Map.of(), solid) == null, "no block: no plug");
        check(LeakPlug.choose(held("minecraft:torch", "minecraft:oak_slab"), Map.of(), solid) == null,
                "non-solid only: no plug");
        check(LeakPlug.choose(held("minecraft:sand", "minecraft:red_sand", "minecraft:gravel",
                "minecraft:white_concrete_powder"), Map.of(), id -> true) == null, "gravity-only: no plug");
        check(LeakPlug.choose(held("minecraft:diamond_ore", "minecraft:deepslate_iron_ore", "minecraft:iron_block",
                "minecraft:gold_block", "minecraft:raw_iron_block"), Map.of(), id -> true) == null, "valuables are kept");
        check("minecraft:sandstone".equals(LeakPlug.choose(held("minecraft:sand", "minecraft:sandstone"), Map.of(),
                id -> true)), "sandstone is not a gravity block");
        // Wood is what a build or a gather is made of: never spent on a plug.
        check(LeakPlug.choose(held("minecraft:oak_log", "minecraft:stripped_oak_wood", "minecraft:oak_planks",
                "minecraft:crimson_stem", "minecraft:warped_hyphae"), Map.of(), id -> true) == null, "wood is kept");
        check("minecraft:stone".equals(LeakPlug.choose(held("minecraft:oak_log", "minecraft:stone"), Map.of(), solid)),
                "stone plugs where the first block held is a log");
        // A block that held water before it was broken (seagrass, a waterlogged stair) leaves its water behind:
        // nothing flowed in, so there is no leak to plug or watch.
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        check(!LeakPlug.shouldWatch(true, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()), "a creative body plugs nothing");
        check(!LeakPlug.shouldWatch(false, net.minecraft.world.level.block.Blocks.SEAGRASS.defaultBlockState()), "seagrass");
        check(!LeakPlug.shouldWatch(false, net.minecraft.world.level.block.Blocks.KELP_PLANT.defaultBlockState()), "kelp");
        check(!LeakPlug.shouldWatch(false, net.minecraft.world.level.block.Blocks.OAK_STAIRS.defaultBlockState().setValue(
                net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, true)), "waterlogged");
        check(LeakPlug.shouldWatch(false, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()), "dry stone");
        check(LeakPlug.shouldWatch(false, net.minecraft.world.level.block.Blocks.OAK_STAIRS.defaultBlockState()), "dry stair");
        // Live base, January 1: a block of dirt stood between two cells of a water channel, and 68 breaks in a row put a block back.
        var water = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
        var flow = water.setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 7);
        var wall = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
        var open = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        var slab = net.minecraft.world.level.block.Blocks.STONE_SLAB.defaultBlockState();
        var lava = net.minecraft.world.level.block.Blocks.LAVA.defaultBlockState();
        check(LeakPlug.betweenWaters(wall, List.of(water, wall, flow, wall)), "a hole between two waters leaks nowhere");
        check(!LeakPlug.betweenWaters(wall, List.of(water, wall, wall, wall)), "water on one side flows in");
        check(!LeakPlug.betweenWaters(wall, List.of(water, open, flow, wall)), "it would run out at the side");
        check(!LeakPlug.betweenWaters(slab, List.of(water, wall, flow, wall)), "or below");
        check(!LeakPlug.betweenWaters(wall, List.of(water, wall, lava, wall)), "never with lava");
        // Run 20261121T180806599463Z plugged site-prep water with 21 of the house's cobblestone and ran short.
        var cobble = new java.util.LinkedHashMap<String, Integer>();
        cobble.put("minecraft:cobblestone", 39);
        cobble.put("minecraft:stone_bricks", 64);
        check("minecraft:stone_bricks".equals(LeakPlug.choose(cobble, Map.of("minecraft:cobblestone", 39), solid)),
                "the build's own cobblestone is kept back");
        cobble.put("minecraft:cobblestone", 40);
        check("minecraft:cobblestone".equals(LeakPlug.choose(cobble, Map.of("minecraft:cobblestone", 39), solid)),
                "spare cobblestone beyond the build plugs");
        check(LeakPlug.choose(held("minecraft:dirt"), Map.of("minecraft:dirt", 64), solid) == null,
                "nothing spare: no plug");
        check(LeakPlug.keep(com.google.gson.JsonParser.parseString(
                "{\"items\":{\"minecraft:cobblestone\":39}}").getAsJsonObject())
                .equals(Map.of("minecraft:cobblestone", 39)), "plug_keep parses");
        for (String bad : List.of("{\"items\":{\"cobblestone\":1}}", "{\"items\":{\"minecraft:dirt\":-1}}",
                "{\"items\":[]}", "{}")) {
            boolean refused = false;
            try { LeakPlug.keep(com.google.gson.JsonParser.parseString(bad).getAsJsonObject()); }
            catch (RuntimeException expected) { refused = true; }
            check(refused, "plug_keep refuses " + bad);
        }
        // Run 20261121T194310764564Z: a plug with nothing spare emitted item=null and Map.copyOf crashed the server tick.
        var noBlock = new java.util.LinkedHashMap<String, Object>();
        noBlock.put("fluid", "water");
        noBlock.put("item", null);
        check(BodyRuntime.eventData(noBlock).equals(Map.of("fluid", "water")), "event data drops null values");

        // The tool of a break: the one asked for, the body's best when none is, and no item for the bare hand.
        check("minecraft:stone_axe".equals(BreakTask.toolFor(request("{\"tool\":\"minecraft:stone_axe\"}"), () -> "best")),
                "the tool asked for");
        check("best".equals(BreakTask.toolFor(request("{}"), () -> "best")), "none asked: the best held");
        check(BreakTask.toolFor(request("{\"tool\":\"hand\"}"), () -> "best") == null, "the bare hand, never the best held");
        // The fastest carried tool fells a log (vanilla speeds: stone axe 4, iron 6, gold 12, hand 1).
        var stone = new BreakTask.Held("minecraft:stone_axe", true, 4f);
        var iron = new BreakTask.Held("minecraft:iron_axe", true, 6f);
        var gold = new BreakTask.Held("minecraft:golden_axe", true, 12f);
        var dirt = new BreakTask.Held("minecraft:dirt", false, 1f);
        check("minecraft:iron_axe".equals(BreakTask.bestOf(List.of(stone, iron))), "iron over stone");
        check("minecraft:iron_axe".equals(BreakTask.bestOf(List.of(iron, stone))), "whatever the slot order");
        check("minecraft:golden_axe".equals(BreakTask.bestOf(List.of(stone, gold, iron))), "speed alone ranks axes");
        check("minecraft:stone_axe".equals(BreakTask.bestOf(List.of(dirt, stone))), "a tool over a block");
        check(BreakTask.bestOf(List.of(dirt)) == null, "nothing faster than the hand: the bare hand");
        check(BreakTask.bestOf(List.of()) == null, "nothing held: the bare hand");
        // Correct-for-drops wins over a faster wrong tool (a stone pickaxe on iron ore beats a fast golden one).
        var goldPick = new BreakTask.Held("minecraft:golden_pickaxe", false, 12f);
        var stonePick = new BreakTask.Held("minecraft:stone_pickaxe", true, 4f);
        check("minecraft:stone_pickaxe".equals(BreakTask.bestOf(List.of(goldPick, stonePick))), "drops before speed");
        System.out.println("BreakTaskTest ok");
    }
}
