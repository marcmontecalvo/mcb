package com.vulpine.mcb.core.sim;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.Loot;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.BlockState;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/** Reads the loot observations from the same vanilla pack as block and item facts. */
final class PackLoot {
    private static final List<String> TIERS = List.of("hand", "wood", "stone", "iron", "diamond", "netherite");

    private static final class Data {
        static final JsonObject BLOCKS = read("drops", "drops");
        static final JsonObject ANIMALS = read("mobs", "mobs");
        static final JsonObject FOODS = read("foods", "foods");
    }

    private PackLoot() {}

    static Map<String, Integer> block(String state, String tool, BlockTable blocks, RandomGenerator random) {
        String block = BlockState.name(state);
        if (BlockState.isAir(block) || blocks.liquid(state)) return Map.of();
        if (block.endsWith("_door") && "upper".equals(BlockState.property(state, "half"))) return Map.of();
        var source = GamePack.vanilla().sources().get(block);
        if (source != null && source.crop() != null && source.ripe(state)) return roll(source.gives(), random);
        ItemFacts.Tool facts = tool == null ? null : ItemFacts.vanilla().tool(tool);
        if (facts != null && facts.kind().equals("shears") && (block.endsWith("_leaves") || block.equals("minecraft:vine")
            || block.equals("minecraft:cobweb") || block.endsWith("grass") || block.endsWith("fern"))) return Map.of(block, 1);
        if (!blocks.harvestable(state, tool)) return Map.of();
        JsonObject table = Data.BLOCKS.getAsJsonObject(block);
        if (table == null) {
            String item = blocks.item(state);
            return item == null ? Map.of() : Map.of(item, 1);
        }
        int tier = facts != null && blocks.toolKinds(state).contains(facts.kind()) ? tier(facts.tier()) : 0;
        for (int i = tier; i >= 0; i--) {
            if (!table.has(TIERS.get(i))) continue;
            Map<String, Integer> loot = roll(table.getAsJsonArray(TIERS.get(i)), random);
            if ("double".equals(BlockState.property(state, "type")) && block.endsWith("_slab")) {
                loot.replaceAll((item, n) -> n * 2);
            }
            return loot;
        }
        return Map.of();
    }

    private static int tier(String tier) {
        if ("gold".equals(tier)) return 1;
        if ("copper".equals(tier)) return 2;
        return Math.max(0, TIERS.indexOf(tier));
    }

    static JsonObject animal(String id) { return Data.ANIMALS.getAsJsonObject(id); }

    static double saturation(String food) {
        JsonObject data = Data.FOODS.getAsJsonObject(food);
        return data == null ? 0 : data.get("saturation").getAsDouble();
    }

    private static Map<String, Integer> roll(List<Loot> gives, RandomGenerator random) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Loot loot : gives) {
            if (random.nextDouble() < loot.chance()) out.merge(loot.item(), random.nextInt(loot.min(), loot.max() + 1), Integer::sum);
        }
        return out;
    }

    static Map<String, Integer> roll(JsonArray entries, RandomGenerator random) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (entries == null) return out;
        if (alternatives(entries)) {
            double at = random.nextDouble();
            for (var value : entries) {
                at -= value.getAsJsonObject().get("chance").getAsDouble();
                if (at < 0) {
                    give(out, value.getAsJsonObject(), random);
                    break;
                }
            }
            return out;
        }
        for (var value : entries) {
            var row = value.getAsJsonObject();
            if (row.has("chance") && random.nextDouble() >= row.get("chance").getAsDouble()) continue;
            give(out, row, random);
        }
        return out;
    }

    /** Several rows whose chances add up to one are the outcomes of one choice (gravel or flint). */
    private static boolean alternatives(JsonArray entries) {
        double sum = 0;
        for (var value : entries) sum += value.getAsJsonObject().has("chance") ? value.getAsJsonObject().get("chance").getAsDouble() : 2;
        return entries.size() > 1 && Math.abs(sum - 1) < 1e-9;
    }

    private static void give(Map<String, Integer> out, JsonObject row, RandomGenerator random) {
        String item = row.get(row.has("gives") ? "gives" : "item").getAsString();
        int min = row.get("min").getAsInt(), max = row.get("max").getAsInt();
        out.merge(item, min == max ? min : random.nextInt(min, max + 1), Integer::sum);
    }

    private static JsonObject read(String resource, String key) {
        try (var in = GamePack.class.getResourceAsStream("pack/" + resource + ".json")) {
            if (in == null) throw new IllegalStateException(resource + " is missing from the game pack");
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonObject(key);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
