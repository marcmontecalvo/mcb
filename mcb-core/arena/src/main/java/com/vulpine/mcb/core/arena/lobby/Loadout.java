package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * A kit written as its parts, {@code sword+bow+armor}: one of each weapon, arrows with the bow, a full set of armor, food and
 * potions. {@code all} is every weapon at once and {@code fist} nothing. The lab's combat trials use the same words
 * ({@code combat_trial.kit}); golden/arena/loadouts.json holds both to the same items.
 */
final class Loadout {
    private static final List<String> PARTS = List.of("sword", "axe", "spear", "bow", "trident", "mace", "burst_mace", "wind_charge",
        "shield", "armor", "food", "potions", "fist");
    private static final List<String> ALL = List.of("sword", "axe", "spear", "bow");
    /** The parts made of the weapon material. */
    private static final List<String> TIERED = List.of("sword", "axe", "spear");
    private static final List<String> WEAPON_TIERS = List.of("wooden", "stone", "copper", "golden", "iron", "diamond", "netherite");
    private static final List<String> ARMOR_TIERS = List.of("leather", "chainmail", "copper", "golden", "iron", "diamond", "netherite");
    private static final List<String> ARMOR = List.of("helmet", "chestplate", "leggings", "boots");

    /** A potion never stacks, so each is an item of its own. */
    private record Potion(String item, String brew, int count) { }

    private static final List<Potion> POTIONS = List.of(
        new Potion("potion", "strong_healing", 2), new Potion("potion", "strength", 1), new Potion("potion", "swiftness", 1),
        new Potion("potion", "regeneration", 1), new Potion("potion", "fire_resistance", 1),
        new Potion("splash_potion", "strong_healing", 3), new Potion("splash_potion", "strong_harming", 2),
        new Potion("splash_potion", "weakness", 1), new Potion("splash_potion", "slowness", 1), new Potion("splash_potion", "poison", 1));

    private Loadout() { }

    /** The items to give; {@code armor} null for armor of the weapons' material. IllegalArgumentException names what is wrong. */
    static JsonArray of(String text, String tier, String armor) {
        var parts = new ArrayList<String>();
        for (var part : text.split("\\+", -1)) {
            if (part.equals("all")) parts.addAll(ALL);
            else parts.add(part);
        }
        if (!PARTS.containsAll(parts) || new HashSet<>(parts).size() < parts.size() || parts.size() > 1 && parts.contains("fist"))
            throw new IllegalArgumentException("weapon must be one of " + String.join(", ", PARTS) + " or all, or several joined by +");
        var plate = armor == null || armor.isEmpty() ? tier : armor;
        if (parts.stream().anyMatch(TIERED::contains)) requireTier("weapon", tier, WEAPON_TIERS);
        if (parts.contains("armor")) requireTier("armor", plate, ARMOR_TIERS);
        var out = new JsonArray();
        for (var part : parts) add(out, part, tier, plate);
        return out;
    }

    private static void requireTier(String what, String tier, List<String> tiers) {
        if (!tiers.contains(tier)) throw new IllegalArgumentException(what + " material must be one of " + String.join(", ", tiers));
    }

    private static void add(JsonArray out, String part, String tier, String plate) {
        switch (part) {
            case "bow" -> {
                item(out, "bow", 1);
                item(out, "arrow", 64);
            }
            // a thrown trident flies back: Loyalty III, the quickest return
            case "trident" -> enchant(item(out, "trident", 1), Map.of("loyalty", 3));
            case "burst_mace" -> enchant(item(out, "mace", 1), Map.of("density", 5, "wind_burst", 3, "unbreaking", 3));
            case "wind_charge" -> item(out, part, 8);
            case "shield", "mace" -> item(out, part, 1);
            case "armor" -> ARMOR.forEach(piece -> item(out, plate + "_" + piece, 1));
            case "food" -> {
                item(out, "cooked_beef", 16);
                item(out, "golden_apple", 2);
            }
            case "potions" -> {
                for (var potion : POTIONS)
                    for (int i = 0; i < potion.count; i++) item(out, potion.item, 1).addProperty("potion", "minecraft:" + potion.brew);
            }
            case "fist" -> { }
            default -> item(out, tier + "_" + part, 1);
        }
    }

    private static JsonObject item(JsonArray out, String id, int count) {
        var item = new JsonObject();
        item.addProperty("item", "minecraft:" + id);
        item.addProperty("count", count);
        out.add(item);
        return item;
    }

    private static void enchant(JsonObject item, Map<String, Integer> levels) {
        var enchantments = new JsonObject();
        levels.forEach((name, level) -> enchantments.addProperty("minecraft:" + name, level));
        item.add("enchantments", enchantments);
    }
}
