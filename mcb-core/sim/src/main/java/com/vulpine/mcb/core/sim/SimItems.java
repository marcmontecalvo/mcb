package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.world.BlockState;
import java.util.List;
import java.util.Set;

/**
 * Item and block facts the simulator needs: which item places a state, what a broken block
 * drops, stack sizes, tool classes, food. Small vanilla tables, not the full pack. Ids may be
 * bare; they are namespaced ({@code minecraft:}) before lookup.
 */
public final class SimItems {
    private SimItems() {}

    private static final String HAND = "hand";
    private static final List<String> TOOL_CLASSES = List.of("shovel", "axe", "pickaxe", "hoe", "sword");
    private static final List<String> TIERS = List.of("wooden", "stone", "iron", "golden", "diamond", "netherite");
    private static final Set<String> WOOD_TYPES = Set.of(
        "oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak", "bamboo",
        "crimson", "warped");
    private static final Set<String> WOOD_PARTS = Set.of(
        "log", "wood", "stem", "hyphae", "planks", "stairs", "slab", "fence", "fence_gate", "door", "trapdoor");
    private static final Set<String> SHOVEL_BLOCKS = Set.of(
        "dirt", "coarse_dirt", "grass_block", "podzol", "sand", "red_sand", "gravel", "clay", "snow", "farmland",
        "mud", "mycelium", "dirt_path");
    private static final Set<String> AXE_BLOCKS = Set.of(
        "chest", "barrel", "crafting_table", "ladder", "bookshelf", "campfire");
    private static final Set<String> PICKAXE_BLOCKS = Set.of(
        "stone", "cobblestone", "mossy_cobblestone", "andesite", "diorite", "granite", "deepslate",
        "cobbled_deepslate", "furnace", "blast_furnace", "lantern", "soul_lantern", "obsidian", "iron_block",
        "gold_block", "diamond_block", "emerald_block", "lapis_block", "redstone_block", "coal_block",
        "copper_block", "netherite_block", "sandstone", "red_sandstone", "netherrack", "end_stone", "smooth_stone",
        "terracotta");
    private static final Set<String> FOOD = Set.of(
        "cooked_beef", "cooked_porkchop", "cooked_chicken", "cooked_mutton", "cooked_cod", "cooked_salmon", "bread",
        "baked_potato", "apple", "golden_carrot", "carrot", "beef", "porkchop", "chicken", "mutton", "potato",
        "sweet_berries", "cookie", "pumpkin_pie", "melon_slice", "dried_kelp");
    private static final Set<String> STACK_16 = Set.of("ender_pearl", "snowball", "egg", "bucket", "honey_bottle");

    /** Tool class of an item id: shovel, axe, pickaxe, hoe, sword, shears or {@code hand} (null or anything else). */
    public static String toolClass(String item) {
        if (item == null) return HAND;
        String b = Blocks.bare(item);
        if (b.equals("shears")) return "shears";
        for (String c : TOOL_CLASSES) {
            // The underscore keeps "iron_pickaxe" from matching "_axe" by accident of spelling.
            if (b.endsWith("_" + c)) return c;
        }
        return HAND;
    }

    /**
     * Tier of a tool item (wooden, stone, iron, golden, diamond, netherite), or {@code hand} for
     * a non-tool or shears (shears have no tier).
     */
    public static String toolTier(String item) {
        String kind = toolClass(item);
        if (kind.equals(HAND) || kind.equals("shears")) return HAND;
        String b = Blocks.bare(item);
        for (String t : TIERS) {
            if (b.startsWith(t + "_")) return t;
        }
        return HAND;
    }

    /** The tool class that mines a block (namespaced name) fastest, or {@code hand} when none does. */
    public static String toolFor(String block) {
        String b = Blocks.bare(block);
        if (b.endsWith("_concrete_powder") || SHOVEL_BLOCKS.contains(b)) return "shovel";
        if (isWoodBlock(b) || AXE_BLOCKS.contains(b)) return "axe";
        if (b.endsWith("_leaves") || b.equals("hay_block") || b.equals("moss_block") || b.equals("sculk")) return "hoe";
        if (b.equals("vine") || b.equals("cobweb")) return "shears";
        return isPickaxeBlock(b) ? "pickaxe" : HAND;
    }

    /** The block drops nothing unless mined with its tool class (stone, ores, bricks). */
    public static boolean needsTool(String block) {
        return toolFor(block).equals("pickaxe");
    }

    /** The item a body must hold to place {@code state} (canonical state text). */
    public static String itemFor(String state) {
        String b = Blocks.bare(nameOf(state));
        String item = switch (b) {
            case "wall_torch" -> "torch";
            case "soul_wall_torch" -> "soul_torch";
            case "redstone_wall_torch" -> "redstone_torch";
            case "redstone_wire" -> "redstone";
            case "tripwire" -> "string";
            default -> {
                if (b.startsWith("potted_")) yield "flower_pot";
                if (b.endsWith("_wall_sign")) yield b.replace("_wall_sign", "_sign");
                if (b.endsWith("_wall_banner")) yield b.replace("_wall_banner", "_banner");
                yield b;
            }
        };
        return "minecraft:" + item;
    }

    /**
     * What breaking {@code state} with {@code tool} gives (item id), or null for nothing. Vine and
     * cobweb drop only to shears. A double slab still gives one item: the sim does not model two.
     */
    public static String dropOf(String state, String tool) {
        if (state == null) return null;
        String name = nameOf(state);
        String b = Blocks.bare(name);
        String kind = toolClass(tool);
        if (BlockState.isAir(name) || Blocks.isFluid(name)) return null;
        if (b.endsWith("_leaves") || b.equals("vine") || b.equals("cobweb")) return kind.equals("shears") ? name : null;
        if (b.equals("short_grass") || b.equals("tall_grass") || b.equals("fern") || b.equals("large_fern")) return null;
        if (b.equals("glass") || b.endsWith("_glass") || b.endsWith("glass_pane")) return null;
        if (needsTool(name) && !kind.equals("pickaxe")) return null;
        if (b.endsWith("_door") && "upper".equals(BlockState.property(state, "half"))) return null;
        return switch (b) {
            case "grass_block", "podzol", "mycelium", "farmland", "dirt_path" -> "minecraft:dirt";
            case "stone" -> "minecraft:cobblestone";
            case "deepslate" -> "minecraft:cobbled_deepslate";
            case "coal_ore", "deepslate_coal_ore" -> "minecraft:coal";
            case "diamond_ore", "deepslate_diamond_ore" -> "minecraft:diamond";
            default -> itemFor(state);
        };
    }

    public static int stackSize(String item) {
        String b = Blocks.bare(item);
        boolean single = !toolClass(item).equals(HAND) || b.endsWith("shulker_box") || b.endsWith("_bed")
            || b.equals("potion") || b.endsWith("_bucket") || b.endsWith("_helmet") || b.endsWith("_chestplate")
            || b.endsWith("_leggings") || b.endsWith("_boots");
        if (single) return 1;
        if (STACK_16.contains(b) || b.endsWith("_sign") || b.endsWith("_banner")) return 16;
        return 64;
    }

    public static boolean isFood(String item) {
        return FOOD.contains(Blocks.bare(item));
    }

    private static boolean isWoodBlock(String b) {
        String base = b.startsWith("stripped_") ? b.substring("stripped_".length()) : b;
        for (String type : WOOD_TYPES) {
            if (base.startsWith(type + "_") && WOOD_PARTS.contains(base.substring(type.length() + 1))) return true;
        }
        return false;
    }

    private static boolean isPickaxeBlock(String b) {
        // Wood stairs and slabs were taken by the axe check, so these suffixes mean stone.
        return PICKAXE_BLOCKS.contains(b) || b.endsWith("_ore") || b.endsWith("bricks") || b.endsWith("_terracotta")
            || b.endsWith("_concrete") || b.startsWith("polished_") || b.endsWith("_stairs") || b.endsWith("_slab")
            || b.endsWith("_wall");
    }

    /** Namespaced block name of a state text, without parsing its properties. */
    private static String nameOf(String state) {
        int open = state.indexOf('[');
        String name = (open < 0 ? state : state.substring(0, open)).strip();
        return name.indexOf(':') < 0 ? "minecraft:" + name : name;
    }
}
