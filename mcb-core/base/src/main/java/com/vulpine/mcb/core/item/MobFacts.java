package com.vulpine.mcb.core.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the game says about a kind of creature.
 *
 * @param category the game's spawn category: creature, monster, water_creature, ...
 * @param passive it does not attack on sight
 * @param drops what it leaves when a player kills it
 * @param interactions what it gives when used with an item
 */
public record MobFacts(String category, boolean passive, double health, List<Loot> drops, List<Interaction> interactions) {
    /** Of a creature the pack gives no health for. */
    public static final double DEFAULT_HEALTH = 10;

    /** Using it with {@code item} gives {@code gives}. */
    public record Interaction(String item, Loot gives) {}

    public MobFacts {
        drops = List.copyOf(drops);
        interactions = List.copyOf(interactions);
    }

    /** Parses a pack's mobs.json, in id order; null is no creatures. */
    static Map<String, MobFacts> fromJson(String json) {
        if (json == null) return Map.of();
        Map<String, MobFacts> out = new TreeMap<>();
        JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("mobs").entrySet()
            .forEach(e -> out.put(e.getKey(), parse(e.getValue().getAsJsonObject())));
        return Collections.unmodifiableMap(out);
    }

    private static MobFacts parse(JsonObject mob) {
        List<Interaction> interactions = new ArrayList<>();
        if (mob.has("interactions")) {
            for (JsonElement e : mob.getAsJsonArray("interactions")) {
                JsonObject i = e.getAsJsonObject();
                if (i.has("gives")) interactions.add(new Interaction(i.get("item").getAsString(), DropTable.loot(i, "gives")));
            }
        }
        return new MobFacts(mob.get("category").getAsString(), mob.get("passive").getAsBoolean(),
            mob.has("health") ? mob.get("health").getAsDouble() : DEFAULT_HEALTH,
            mob.has("killed_by_player") ? DropTable.loot(mob.get("killed_by_player")) : List.of(), interactions);
    }
}
