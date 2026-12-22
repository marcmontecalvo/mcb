package com.vulpine.mcb.core.arena.kit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The one catalog of what a kit may hold: items, combat potions and enchantments, with the power points the score
 * reads. Nothing outside it can be given: no creative items, no raw NBT, no grief or escape tools.
 */
public final class Catalog {
    public static final String NAMESPACE = "minecraft:";

    /**
     * One allowed item. {@code category} is the weapon type, armor piece or kind ("sword", "helmet", "shield",
     * "ammo"...); {@code group} is melee/ranged/armor/offhand/ammo/food/potion/utility; {@code slot} is the library
     * slot.
     */
    public record Item(String id, String label, String category, String group, String slot, int maxStack,
            boolean damageable, boolean requiresPotion, int powerPoints) {}

    /** One allowed enchantment: its vanilla maximum level, the item categories it fits and what it conflicts with. */
    public record Enchant(String id, String label, int maxLevel, Set<String> categories, Set<String> conflicts,
            int powerPerLevel) {}

    private static final Map<String, Item> ITEMS = new LinkedHashMap<>();
    private static final Map<String, Enchant> ENCHANTS = new LinkedHashMap<>();
    private static final List<String> POTIONS;

    private static final List<String> MELEE_TIERS = List.of("wooden", "stone", "copper", "golden", "iron", "diamond", "netherite");
    private static final int[] MELEE_POINTS = {6, 9, 10, 8, 12, 16, 18};
    private static final List<String> ARMOR_TIERS =
            List.of("leather", "chainmail", "copper", "golden", "iron", "diamond", "netherite");
    private static final int[][] ARMOR_POINTS = {
        {2, 4, 3, 2}, {3, 6, 5, 2}, {3, 7, 5, 3}, {3, 6, 4, 2}, {4, 8, 6, 4}, {6, 11, 9, 6}, {7, 13, 10, 7}};
    private static final List<String> ARMOR_PIECES = List.of("helmet", "chestplate", "leggings", "boots");
    private static final List<String> DAMAGEABLE_CATEGORIES = List.of("sword", "axe", "spear", "mace", "trident", "bow",
            "crossbow", "helmet", "chestplate", "leggings", "boots", "shield", "elytra");

    static {
        for (int t = 0; t < MELEE_TIERS.size(); t++) {
            for (var type : List.of("sword", "axe", "spear")) {
                add(MELEE_TIERS.get(t) + "_" + type, null, type, "melee", "weapon", 1, true, false, MELEE_POINTS[t]);
            }
        }
        add("mace", null, "mace", "melee", "weapon", 1, true, false, 16);
        add("trident", null, "trident", "melee", "weapon", 1, true, false, 14);
        add("bow", null, "bow", "ranged", "weapon", 1, true, false, 11);
        add("crossbow", null, "crossbow", "ranged", "weapon", 1, true, false, 11);
        for (int t = 0; t < ARMOR_TIERS.size(); t++) {
            for (int p = 0; p < ARMOR_PIECES.size(); p++) {
                var piece = ARMOR_PIECES.get(p);
                add(ARMOR_TIERS.get(t) + "_" + piece, null, piece, "armor", piece, 1, true, false, ARMOR_POINTS[t][p]);
            }
        }
        // Wings take the chest slot, so a kit wears an elytra or a chestplate, never both.
        add("elytra", null, "elytra", "armor", "chestplate", 1, true, false, 4);
        add("turtle_helmet", "Turtle Shell", "helmet", "armor", "helmet", 1, true, false, 5);
        add("shield", null, "shield", "offhand", "offhand", 1, true, false, 6);
        add("totem_of_undying", null, "totem", "offhand", "offhand", 1, false, false, 16);
        add("arrow", null, "ammo", "ammo", "ammo", 64, false, false, 0);
        add("spectral_arrow", null, "ammo", "ammo", "ammo", 64, false, false, 0);
        add("tipped_arrow", null, "ammo", "ammo", "ammo", 64, false, true, 0);
        for (var food : List.of("cooked_beef", "cooked_porkchop", "cooked_chicken", "cooked_mutton", "bread", "golden_carrot")) {
            add(food, null, "food", "food", "food", 64, false, false, 0);
        }
        add("golden_apple", null, "golden_apple", "food", "food", 64, false, false, 3);
        // Potions stack to one: every bottle is its own give entry and its own inventory slot.
        for (var bottle : List.of("potion", "splash_potion", "lingering_potion")) {
            add(bottle, null, "potion", "potion", "potion", 1, false, true, 3);
        }
        // A wind charge launches the bot for its mace opener; on its own it adds no strength to a kit.
        add("wind_charge", null, "wind_charge", "utility", "utility", 64, false, false, 0);
        // Rockets boost an elytra glide and pearls are the escape and gap-closer; neither adds strength on its own.
        add("firework_rocket", null, "firework_rocket", "utility", "utility", 64, false, false, 0);
        add("ender_pearl", null, "ender_pearl", "utility", "utility", 16, false, false, 0);
        // The cushion under a dive or Riptide smash: a water bucket is the one bucket a fighter may carry (lava stays refused).
        add("water_bucket", null, "water_bucket", "utility", "utility", 1, false, false, 0);

        var potions = new ArrayList<String>();
        for (var id : List.of("healing", "strong_healing", "regeneration", "long_regeneration", "strong_regeneration",
                "swiftness", "long_swiftness", "strong_swiftness", "strength", "long_strength", "strong_strength",
                "fire_resistance", "long_fire_resistance", "leaping", "long_leaping", "strong_leaping", "harming",
                "strong_harming", "poison", "long_poison", "strong_poison", "weakness", "long_weakness", "slowness",
                "long_slowness", "strong_slowness", "turtle_master", "long_turtle_master", "strong_turtle_master",
                "slow_falling", "long_slow_falling")) {
            potions.add(NAMESPACE + id);
        }
        POTIONS = Collections.unmodifiableList(potions);

        // Spears (1.21.11) take the sharp-weapon enchantments; the shipped raid presets carry a sharp netherite spear.
        enchant("sharpness", 5, List.of("sword", "axe", "spear"), 3);
        enchant("smite", 5, List.of("sword", "axe", "spear", "mace"), 2);
        enchant("bane_of_arthropods", 5, List.of("sword", "axe", "spear", "mace"), 1);
        enchant("knockback", 2, List.of("sword", "spear"), 2);
        enchant("fire_aspect", 2, List.of("sword", "spear"), 2);
        enchant("sweeping_edge", 3, List.of("sword"), 2);
        enchant("power", 5, List.of("bow"), 3);
        enchant("punch", 2, List.of("bow"), 2);
        enchant("flame", 1, List.of("bow"), 3);
        enchant("infinity", 1, List.of("bow"), 3);
        enchant("quick_charge", 3, List.of("crossbow"), 2);
        enchant("multishot", 1, List.of("crossbow"), 3);
        enchant("piercing", 4, List.of("crossbow"), 2);
        enchant("loyalty", 3, List.of("trident"), 2);
        enchant("impaling", 5, List.of("trident"), 2);
        enchant("riptide", 3, List.of("trident"), 2);
        enchant("channeling", 1, List.of("trident"), 2);
        enchant("density", 5, List.of("mace"), 3);
        enchant("breach", 4, List.of("mace"), 3);
        enchant("wind_burst", 3, List.of("mace"), 2);
        // Lunge (1.21.11): a spear charge that closes distance; the bots' lunge move needs it.
        enchant("lunge", 3, List.of("spear"), 2);
        enchant("protection", 4, ARMOR_PIECES, 2);
        enchant("fire_protection", 4, ARMOR_PIECES, 2);
        enchant("blast_protection", 4, ARMOR_PIECES, 2);
        enchant("projectile_protection", 4, ARMOR_PIECES, 2);
        enchant("thorns", 3, ARMOR_PIECES, 2);
        enchant("respiration", 3, List.of("helmet"), 1);
        enchant("aqua_affinity", 1, List.of("helmet"), 1);
        enchant("swift_sneak", 3, List.of("leggings"), 1);
        enchant("feather_falling", 4, List.of("boots"), 2);
        enchant("depth_strider", 3, List.of("boots"), 1);
        enchant("soul_speed", 3, List.of("boots"), 1);
        enchant("frost_walker", 2, List.of("boots"), 1);
        enchant("unbreaking", 3, DAMAGEABLE_CATEGORIES, 1);
        enchant("mending", 1, DAMAGEABLE_CATEGORIES, 1);

        // A conflict group means no two of its members on one item; an enchantment's conflicts are the union of its
        // groups minus itself.
        var groups = List.of(
                List.of("sharpness", "smite", "bane_of_arthropods"),
                List.of("density", "breach", "smite", "bane_of_arthropods"),
                List.of("protection", "fire_protection", "blast_protection", "projectile_protection"),
                List.of("multishot", "piercing"),
                List.of("infinity", "mending"),
                List.of("loyalty", "riptide"),
                List.of("channeling", "riptide"),
                List.of("depth_strider", "frost_walker"));
        var conflicts = new LinkedHashMap<String, Set<String>>();
        for (var group : groups) {
            for (var member : group) {
                var set = conflicts.computeIfAbsent(NAMESPACE + member, k -> new TreeSet<>());
                for (var other : group) {
                    if (!other.equals(member)) set.add(NAMESPACE + other);
                }
            }
        }
        conflicts.forEach((id, set) -> {
            var e = ENCHANTS.get(id);
            ENCHANTS.put(id, new Enchant(e.id(), e.label(), e.maxLevel(), e.categories(),
                    Collections.unmodifiableSet(set), e.powerPerLevel()));
        });
    }

    private Catalog() {}

    private static void add(String id, String label, String category, String group, String slot, int maxStack,
            boolean damageable, boolean requiresPotion, int points) {
        var full = NAMESPACE + id;
        ITEMS.put(full, new Item(full, label != null ? label : label(id), category, group, slot, maxStack, damageable,
                requiresPotion, points));
    }

    private static void enchant(String id, int maxLevel, List<String> categories, int perLevel) {
        var full = NAMESPACE + id;
        ENCHANTS.put(full, new Enchant(full, label(id), maxLevel, Collections.unmodifiableSet(new TreeSet<>(categories)),
                Set.of(), perLevel));
    }

    static String label(String id) {
        var out = new StringBuilder();
        for (var word : id.replace(NAMESPACE, "").split("_")) {
            if (!out.isEmpty()) out.append(' ');
            out.append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
        }
        return out.toString();
    }

    public static Item item(String id) {
        return id == null ? null : ITEMS.get(id);
    }

    public static List<Item> items() {
        return List.copyOf(ITEMS.values());
    }

    public static Enchant enchant(String id) {
        return id == null ? null : ENCHANTS.get(id);
    }

    public static List<Enchant> enchantments() {
        return List.copyOf(ENCHANTS.values());
    }

    public static List<String> potions() {
        return POTIONS;
    }

    public static boolean isPotion(String id) {
        return id != null && POTIONS.contains(id);
    }
}
