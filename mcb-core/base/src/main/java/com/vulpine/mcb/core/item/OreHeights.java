package com.vulpine.mcb.core.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

/**
 * At what height the overworld's ores lie, from the game's own ore features (the knowledge dump's {@code ores.json}):
 * how many blocks of an ore a chunk is expected to hold at each height. The nether's ores are left out, since the
 * heights in the file are told for the overworld's floor and ceiling.
 */
public final class OreHeights {
    /** Bedrock lies in the lowest five layers: nobody digs there. */
    private static final int BEDROCK = 5;
    /** A height with this share of the ore of the best one is good enough to stay at. */
    private static final double GOOD = 0.5;
    /** Heights whose ore differs by less than this share have the same: only rounding is between them. */
    private static final double SAME = 1e-9;

    /** One ore feature: the blocks it makes and how many of them it puts at each height, from the floor up. */
    private record Feature(Set<String> blocks, double[] perLayer) {}

    private final int floor;
    private final int ceiling;
    private final List<Feature> features;

    private OreHeights(int floor, int ceiling, List<Feature> features) {
        this.floor = floor;
        this.ceiling = ceiling;
        this.features = List.copyOf(features);
    }

    /** Null is a pack that says nothing of ores. */
    static OreHeights fromJson(String json) {
        if (json == null) return new OreHeights(0, -1, List.of());
        JsonObject file = JsonParser.parseString(json).getAsJsonObject();
        int floor = file.get("min_y").getAsInt(), ceiling = file.get("max_y").getAsInt();
        var ores = file.getAsJsonObject("ores");
        var overworld = new HashSet<String>();
        var found = new ArrayList<JsonObject>();
        ores.entrySet().forEach(e -> {
            JsonObject ore = e.getValue().getAsJsonObject();
            if (nether(ore)) return;
            found.add(ore);
            biomes(ore).forEach(b -> overworld.add(b.getAsString()));
        });
        var features = new ArrayList<Feature>();
        for (JsonObject ore : found) {
            var blocks = new HashSet<String>();
            for (JsonElement t : targets(ore)) blocks.add(t.getAsJsonObject().get("state").getAsString());
            // An ore of a few biomes counts for as much of the world as they are: the emeralds of the mountains, badlands gold.
            double share = overworld.isEmpty() ? 1 : biomes(ore).size() / (double) overworld.size();
            features.add(new Feature(blocks, layers(ore, share, floor, ceiling)));
        }
        return new OreHeights(floor, ceiling, features);
    }

    private static Collection<JsonElement> targets(JsonObject ore) {
        return ore.getAsJsonObject("feature").getAsJsonArray("targets").asList();
    }

    private static Collection<JsonElement> biomes(JsonObject ore) {
        return ore.getAsJsonArray("biomes").asList();
    }

    private static boolean nether(JsonObject ore) {
        return targets(ore).stream().allMatch(t -> t.getAsJsonObject().get("target").toString().contains("nether"));
    }

    /** Blocks expected at each height of one chunk: veins times their size, spread over the heights they start at. */
    private static double[] layers(JsonObject ore, double share, int floor, int ceiling) {
        double blocks = share * ore.getAsJsonObject("feature").get("size").getAsInt();
        double[] chance = null;
        for (JsonElement p : ore.getAsJsonArray("placement")) {
            JsonObject placed = p.getAsJsonObject();
            switch (placed.get("type").getAsString()) {
                case "minecraft:count" -> blocks *= mean(placed.get("count"));
                case "minecraft:rarity_filter" -> blocks /= placed.get("chance").getAsInt();
                case "minecraft:height_range" -> chance = chances(placed.getAsJsonObject("height"), floor, ceiling);
                default -> { } // where in the chunk, and the biome: nothing of the height
            }
        }
        if (chance == null) throw new IllegalArgumentException("an ore with no height_range: " + ore);
        for (int i = 0; i < chance.length; i++) chance[i] *= blocks;
        return chance;
    }

    private static double mean(JsonElement count) {
        if (count.isJsonPrimitive()) return count.getAsDouble();
        JsonObject range = count.getAsJsonObject();
        if (!range.get("type").getAsString().equals("minecraft:uniform")) throw new IllegalArgumentException("unknown ore count " + count);
        return (range.get("min_inclusive").getAsInt() + range.get("max_inclusive").getAsInt()) / 2.0;
    }

    /** The chance of each height, drawn as the game draws it: one even roll, or for a trapezoid the sum of two. */
    private static double[] chances(JsonObject height, int floor, int ceiling) {
        int low = anchor(height.getAsJsonObject("min_inclusive"), floor, ceiling);
        int range = anchor(height.getAsJsonObject("max_inclusive"), floor, ceiling) - low;
        int first = switch (height.get("type").getAsString()) {
            case "minecraft:uniform" -> 0;
            case "minecraft:trapezoid" -> Math.max(0, range - (height.has("plateau") ? height.get("plateau").getAsInt() : 0)) / 2;
            default -> throw new IllegalArgumentException("unknown ore height " + height);
        };
        int second = range - first;
        double each = 1.0 / ((first + 1.0) * (second + 1.0));
        double[] out = new double[ceiling - floor + 1];
        for (int a = 0; a <= first; a++) for (int b = 0; b <= second; b++) {
            int at = low + a + b - floor;
            if (at >= 0 && at < out.length) out[at] += each;
        }
        return out;
    }

    private static int anchor(JsonObject at, int floor, int ceiling) {
        if (at.has("absolute")) return at.get("absolute").getAsInt();
        return at.has("above_bottom") ? floor + at.get("above_bottom").getAsInt() : ceiling - at.get("below_top").getAsInt();
    }

    /** How many of these blocks a chunk is expected to hold at one height, on average over the overworld. */
    public double at(Collection<String> blocks, int y) {
        if (y < floor || y > ceiling) return 0;
        return features.stream().filter(f -> blocks.stream().anyMatch(f.blocks()::contains)).mapToDouble(f -> f.perLayer()[y - floor]).sum();
    }

    /**
     * The height to look for these blocks at, for a body at {@code from}: {@code from} itself while that has at least
     * half as much of them as the best height, else the best height, the nearest one where several are as good. Only
     * heights from above the bedrock up to {@code highest} count. Empty when there is none of them there.
     */
    public OptionalInt best(Collection<String> blocks, int from, int highest) {
        int low = floor + BEDROCK, high = Math.min(highest, ceiling);
        double most = 0;
        for (int y = low; y <= high; y++) most = Math.max(most, at(blocks, y));
        if (most == 0) return OptionalInt.empty();
        if (from >= low && at(blocks, from) >= GOOD * most) return OptionalInt.of(from);
        int best = high;
        boolean any = false;
        for (int y = low; y <= high; y++) {
            if (at(blocks, y) < most * (1 - SAME) || any && Math.abs(y - from) >= Math.abs(best - from)) continue;
            best = y;
            any = true;
        }
        return OptionalInt.of(best);
    }
}
