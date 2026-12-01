package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.BlockState;

/**
 * What the simulator asks about items, answered from the game's own tables ({@link ItemFacts},
 * {@link BlockFacts}). Ids may be bare; they are namespaced before lookup.
 */
public final class SimItems {
    private SimItems() {}

    private static final String HAND = "hand";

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

    /** The first item id in a repeatable sample of the pack's drops, or null for nothing. */
    public static String dropOf(String state, String tool) {
        if (state == null) return null;
        return PackLoot.block(BlockState.canonical(state), tool == null ? null : ItemIds.namespaced(tool),
            com.vulpine.mcb.core.reach.BlockTable.vanilla(), new java.util.Random(0)).keySet().stream().findFirst().orElse(null);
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
