package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemIds;
import java.util.List;

/** Item classes the supply rules sort by (port of companion_jobs / build_plan word lists). */
public final class Items {
    /** What a body may climb, bridge and step on: scaffolding first (build_plan.SCAFFOLD_ITEMS). */
    public static final List<String> SCAFFOLD_ITEMS = List.of(
        ItemIds.SCAFFOLDING, ItemIds.DIRT, "minecraft:cobblestone", "minecraft:netherrack");

    public static final List<String> TOOL_WORDS = List.of(
        "_axe", "_pickaxe", "_shovel", "_hoe", "_sword", "shears", "bucket");

    /** build_plan.DETAIL_WORDS: blocks placed after the structure (decor, workstations, glass). */
    public static final List<String> DETAIL_WORDS = List.of(
        "glass", "potted_", "flower_pot", "lantern", "torch", "chain", "trapdoor", "_sign", "banner",
        "carpet", "candle", "button", "pressure_plate", "rail", "_bed", "barrel", "chest", "bookshelf",
        "furnace", "smoker", "hopper", "crafting_table", "campfire", "anvil", "stonecutter", "lectern",
        "loom", "composter", "cauldron", "bell", "leaves", "flower", "item_frame");

    private Items() {}

    public static boolean isTool(String item) {
        return TOOL_WORDS.stream().anyMatch(item::contains);
    }

    public static boolean isScaffold(String item) {
        return SCAFFOLD_ITEMS.contains(item);
    }

    /** An item (or block id) of the build's details: it rides in a trip only after the structure. */
    public static boolean isDetail(String item) {
        int open = item.indexOf('[');
        String id = open < 0 ? item : item.substring(0, open);
        return DETAIL_WORDS.stream().anyMatch(id::contains);
    }

    /** Held through every refill: tools, scaffold items, shulker boxes, food. */
    public static boolean essential(String item, ItemFacts facts) {
        return isTool(item) || isScaffold(item) || item.equals(ItemIds.SHULKER_BOX) || facts.isFood(item);
    }
}
