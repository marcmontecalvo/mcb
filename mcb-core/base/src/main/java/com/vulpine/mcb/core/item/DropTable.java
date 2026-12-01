package com.vulpine.mcb.core.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What each block drops when it is mined with the right kind of tool, by the tool's harvest tier. A tier a
 * block does not list gives what the next lower one gives.
 */
public final class DropTable {
    /** Not a tier of tool: the enchantment has its own column. */
    private static final String SILK_TOUCH = "silk_touch";

    private final List<String> columns;
    private final List<String> tiers;
    private final Map<String, Map<String, List<Loot>>> blocks;

    private DropTable(List<String> columns, Map<String, Map<String, List<Loot>>> blocks) {
        this.columns = List.copyOf(columns);
        this.tiers = columns.stream().filter(t -> !t.equals(SILK_TOUCH)).toList();
        this.blocks = Collections.unmodifiableMap(blocks);
    }

    /** Parses a pack's drops.json; null is a table of nothing. */
    static DropTable fromJson(String json) {
        if (json == null) return new DropTable(List.of(), Map.of());
        JsonObject all = JsonParser.parseString(json).getAsJsonObject();
        List<String> columns = new ArrayList<>();
        for (JsonElement t : all.getAsJsonArray("tools")) columns.add(t.getAsString());
        Map<String, Map<String, List<Loot>>> blocks = new TreeMap<>();
        all.getAsJsonObject("drops").entrySet().forEach(block -> {
            Map<String, List<Loot>> byTier = new TreeMap<>();
            block.getValue().getAsJsonObject().entrySet().forEach(t -> byTier.put(t.getKey(), loot(t.getValue())));
            blocks.put(block.getKey(), byTier);
        });
        return new DropTable(columns, blocks);
    }

    /** A list of drops as the pack writes them; a missing count is one, a missing chance certain. */
    static List<Loot> loot(JsonElement list) {
        List<Loot> out = new ArrayList<>();
        for (JsonElement e : list.getAsJsonArray()) out.add(loot(e.getAsJsonObject(), "item"));
        return List.copyOf(out);
    }

    static Loot loot(JsonObject o, String itemKey) {
        return new Loot(o.get(itemKey).getAsString(), o.has("min") ? o.get("min").getAsInt() : 1,
            o.has("max") ? o.get("max").getAsInt() : 1, o.has("chance") ? o.get("chance").getAsDouble() : 1.0);
    }

    /** Blocks that drop something, in id order. */
    public Set<String> blocks() {
        return blocks.keySet();
    }

    /** The harvest tiers, the bare hand first. */
    public List<String> harvestTiers() {
        return tiers;
    }

    /** How high a harvest tier is: 0 for the bare hand; -1 for what is not one. */
    public int rank(String tier) {
        return tiers.indexOf(tier);
    }

    /** The harvest tier of a rank. */
    public String tier(int rank) {
        return tiers.get(rank);
    }

    /** What {@code block} drops at {@code tier}; nothing for a block or tier the table does not know. */
    public List<Loot> of(String block, String tier) {
        Map<String, List<Loot>> byTier = blocks.getOrDefault(block, Map.of());
        for (int i = columns.indexOf(tier); i >= 0; i--) {
            List<Loot> loot = byTier.get(columns.get(i));
            if (loot != null) return loot;
        }
        return List.of();
    }
}
