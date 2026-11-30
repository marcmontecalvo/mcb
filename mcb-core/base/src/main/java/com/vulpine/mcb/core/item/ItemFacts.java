package com.vulpine.mcb.core.item;

import java.util.Map;
import java.util.Set;

/** What the game says about an item. {@link #vanilla()} is the game's own table; {@link #of} a small fixed one. */
public interface ItemFacts {
    int DEFAULT_STACK = 64;

    /**
     * A tool.
     *
     * @param kind axe, pickaxe, shovel, hoe, sword or shears
     * @param tier wood, gold, stone, copper, iron, diamond, netherite; {@code none} for shears
     * @param speed how fast it mines the blocks it is for
     */
    record Tool(String kind, String tier, double speed) {}

    /** Items per inventory slot. */
    int stackSize(String item);

    /** Hunger points restored; 0 for anything that is not food. */
    int nutrition(String item);

    /** Every item {@link #nutrition} knows as food. */
    Set<String> foods();

    /** Null for anything that is not a tool. */
    Tool tool(String item);

    /** Uses before it breaks; 0 for anything that does not wear. */
    int durability(String item);

    /** How long one burns in a furnace; 0 for anything that is not fuel. */
    int fuelTicks(String item);

    default boolean isFood(String item) {
        return nutrition(item) > 0;
    }

    /** Slots these counts fill when packed into full stacks. */
    default int slots(Map<String, Integer> counts) {
        int n = 0;
        for (var e : counts.entrySet()) {
            if (e.getValue() > 0) n += Math.ceilDiv(e.getValue(), stackSize(e.getKey()));
        }
        return n;
    }

    /** Fixed tables with no tools or fuel: {@code stacks} overrides the default stack of 64; {@code foods} item -> nutrition. */
    static ItemFacts of(Map<String, Integer> stacks, Map<String, Integer> foods) {
        Map<String, ItemTable.Entry> entries = new java.util.TreeMap<>();
        stacks.forEach((item, n) -> entries.put(item, new ItemTable.Entry(n, 0, 0, null)));
        return new ItemTable(entries, foods);
    }

    /** The vanilla game's items. */
    static ItemFacts vanilla() {
        return GamePack.vanilla().items();
    }
}
