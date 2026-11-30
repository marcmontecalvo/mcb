package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.BlockState;

/**
 * What the simulator asks about items, answered from the game's own tables ({@link ItemFacts},
 * {@link BlockFacts}). Only {@link #dropOf} adds rules of its own: the game pack lists no drops. Ids may be
 * bare; they are namespaced ({@code minecraft:}) before lookup.
 */
public final class SimItems {
    private SimItems() {}

    private static final String HAND = "hand", SHEARS = "shears";

    /** Tool class of an item id: shovel, axe, pickaxe, hoe, sword, shears or {@code hand} (null or anything else). */
    public static String toolClass(String item) {
        ItemFacts.Tool tool = tool(item);
        return tool == null ? HAND : tool.kind();
    }

    /** {@code tool} (an item id, or null for the hand) is one of the tools {@code block} is mined fast with. */
    public static boolean mines(String tool, String block) {
        return facts(block).mineable().contains(toolClass(tool));
    }

    /** How fast {@code tool} mines {@code block}, where a bare hand is 1. */
    public static double speed(String tool, String block) {
        return mines(tool, block) ? tool(tool).speed() : 1;
    }

    /** The block drops nothing unless mined with its own tool (stone, ores, bricks). */
    public static boolean needsTool(String block) {
        return facts(block).needsTool();
    }

    /** The item a body must hold to place {@code state} (canonical state text). */
    public static String itemFor(String state) {
        String name = nameOf(state);
        BlockFacts blocks = BlockFacts.vanilla();
        String item = blocks.of(name).item();
        if (item != null) return item;
        // A potted plant is a pot first; it has no item of its own.
        return Blocks.bare(name).startsWith("potted_") ? ItemIds.FLOWER_POT : name;
    }

    /**
     * What breaking {@code state} with {@code tool} gives (item id), or null for nothing. Vine and
     * cobweb drop only to shears. A double slab still gives one item: the sim does not model two. Nor does
     * it model a tool too weak for its block (obsidian with a wooden pickaxe).
     */
    public static String dropOf(String state, String tool) {
        if (state == null) return null;
        String name = nameOf(state);
        String b = Blocks.bare(name);
        if (BlockState.isAir(name) || Blocks.isFluid(name)) return null;
        if (b.endsWith("_leaves") || b.equals("vine") || b.equals("cobweb")) return toolClass(tool).equals(SHEARS) ? name : null;
        if (b.equals("short_grass") || b.equals("tall_grass") || b.equals("fern") || b.equals("large_fern")) return null;
        if (b.equals("glass") || b.endsWith("_glass") || b.endsWith("glass_pane")) return null;
        if (needsTool(name) && !mines(tool, name)) return null;
        if (b.endsWith("_door") && "upper".equals(BlockState.property(state, "half"))) return null;
        return switch (b) {
            case "grass_block", "podzol", "mycelium", "farmland", "dirt_path" -> ItemIds.DIRT;
            case "stone" -> "minecraft:cobblestone";
            case "deepslate" -> "minecraft:cobbled_deepslate";
            case "coal_ore", "deepslate_coal_ore" -> "minecraft:coal";
            case "diamond_ore", "deepslate_diamond_ore" -> "minecraft:diamond";
            default -> itemFor(state);
        };
    }

    public static int stackSize(String item) {
        return ItemFacts.vanilla().stackSize(ItemIds.namespaced(item));
    }

    public static boolean isFood(String item) {
        return nutrition(item) > 0;
    }

    /** Hunger points one restores; 0 for anything that is not food. */
    static int nutrition(String item) {
        return ItemFacts.vanilla().nutrition(ItemIds.namespaced(item));
    }

    private static ItemFacts.Tool tool(String item) {
        return item == null ? null : ItemFacts.vanilla().tool(ItemIds.namespaced(item));
    }

    private static BlockFacts.Fact facts(String block) {
        return BlockFacts.vanilla().of(ItemIds.namespaced(block));
    }

    /** Namespaced block name of a state text, without parsing its properties. */
    private static String nameOf(String state) {
        int open = state.indexOf('[');
        return ItemIds.namespaced((open < 0 ? state : state.substring(0, open)).strip());
    }
}
