package com.vulpine.mcb.core.arena.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The read-only class kits every library starts with: four classic roles plus kits built around the bots' moves. */
public final class BuiltinKits {
    private static final List<Kit> ALL = build();

    private BuiltinKits() {}

    public static List<Kit> all() {
        return ALL;
    }

    public static boolean isBuiltin(String id) {
        return ALL.stream().anyMatch(k -> k.id().equals(id));
    }

    private static GiveEntry g(String item, int count) {
        return new GiveEntry("minecraft:" + item, count, Map.of(), null);
    }

    private static GiveEntry g(String item, int count, String enchant, int level) {
        return new GiveEntry("minecraft:" + item, count, Map.of("minecraft:" + enchant, level), null);
    }

    private static GiveEntry potion(String item, int count, String potion) {
        return new GiveEntry("minecraft:" + item, count, Map.of(), "minecraft:" + potion);
    }

    private static GiveEntry multi(String item, int count, Object... pairs) {
        var enchants = new java.util.LinkedHashMap<String, Integer>();
        for (int i = 0; i < pairs.length; i += 2) {
            enchants.put("minecraft:" + pairs[i], (Integer) pairs[i + 1]);
        }
        return new GiveEntry("minecraft:" + item, count, enchants, null);
    }

    private static List<Kit> build() {
        var kits = new ArrayList<Kit>();
        kits.add(new Kit("fighter", "Fighter",
                "Balanced melee frontline with Sharpness II sword, iron armor, shield, and healing.", List.of(
                        g("iron_sword", 1, "sharpness", 2),
                        g("iron_helmet", 1, "protection", 1), g("iron_chestplate", 1, "protection", 1),
                        g("iron_leggings", 1, "protection", 1), g("iron_boots", 1, "protection", 1),
                        g("shield", 1), g("cooked_beef", 16), g("golden_apple", 2),
                        potion("splash_potion", 2, "strong_healing"))));
        kits.add(new Kit("archer", "Archer",
                "Mobile ranged specialist with Power II Punch I bow, chainmail armor, and swiftness.", List.of(
                        new GiveEntry("minecraft:bow", 1, Map.of("minecraft:power", 2, "minecraft:punch", 1), null),
                        g("arrow", 64), g("stone_sword", 1),
                        g("chainmail_helmet", 1, "protection", 1), g("chainmail_chestplate", 1, "protection", 1),
                        g("chainmail_leggings", 1, "protection", 1),
                        new GiveEntry("minecraft:chainmail_boots", 1,
                                Map.of("minecraft:protection", 1, "minecraft:feather_falling", 1), null),
                        g("cooked_beef", 16), potion("potion", 1, "swiftness"))));
        kits.add(new Kit("tank", "Tank",
                "Heavy anchor with Protection II diamond/iron armor, Unbreaking shield, axe, and regen.", List.of(
                        g("iron_axe", 1),
                        g("iron_helmet", 1, "protection", 2), g("diamond_chestplate", 1, "protection", 2),
                        g("iron_leggings", 1, "protection", 2), g("iron_boots", 1, "protection", 2),
                        g("shield", 1, "unbreaking", 2), g("cooked_beef", 16), g("golden_apple", 3),
                        potion("potion", 1, "regeneration"))));
        kits.add(new Kit("skirmisher", "Skirmisher",
                "Fast hybrid duelist with Knockback sword, Quick Charge crossbow, Loyalty trident, and speed.", List.of(
                        g("iron_sword", 1, "knockback", 1), g("crossbow", 1, "quick_charge", 1), g("arrow", 32),
                        g("trident", 1, "loyalty", 2),
                        g("chainmail_helmet", 1, "protection", 1), g("chainmail_chestplate", 1, "protection", 1),
                        g("chainmail_leggings", 1, "protection", 1), g("chainmail_boots", 1, "protection", 1),
                        g("cooked_beef", 16), potion("potion", 2, "swiftness"),
                        potion("splash_potion", 2, "strong_healing"))));
        kits.add(new Kit("aeronaut", "Aeronaut",
                "Glider that dives from the air: elytra with rockets, a Density mace and a water bucket to land the dive, wind charges to escape.", List.of(
                        multi("elytra", 1, "unbreaking", 3, "mending", 1), g("firework_rocket", 64),
                        multi("mace", 1, "density", 3, "unbreaking", 2),
                        g("water_bucket", 1), g("wind_charge", 8),
                        g("diamond_sword", 1, "sharpness", 3),
                        g("diamond_helmet", 1, "protection", 2), g("diamond_leggings", 1, "protection", 2),
                        g("diamond_boots", 1, "protection", 2), g("cooked_beef", 16), g("golden_apple", 2),
                        potion("potion", 1, "slow_falling"))));
        kits.add(new Kit("breacher", "Breacher",
                "Wind charge launcher: smash from above with a Density mace, Wind Burst bounce, and iron armor.", List.of(
                        multi("mace", 1, "density", 4, "wind_burst", 2, "unbreaking", 2, "mending", 1),
                        g("wind_charge", 16), g("iron_sword", 1),
                        g("iron_helmet", 1, "protection", 2), g("iron_chestplate", 1, "protection", 2),
                        g("iron_leggings", 1, "protection", 2),
                        multi("iron_boots", 1, "protection", 2, "feather_falling", 4),
                        g("shield", 1), g("cooked_beef", 16), g("golden_apple", 2),
                        potion("potion", 1, "slow_falling"))));
        kits.add(new Kit("diver", "Diver",
                "Riptide trident rider: launches through water or rain into a mace smash, with a water bucket and respiration.", List.of(
                        multi("trident", 1, "riptide", 3, "unbreaking", 3), g("iron_sword", 1),
                        multi("mace", 1, "density", 3, "unbreaking", 2), g("water_bucket", 1),
                        g("iron_helmet", 1, "respiration", 2), g("iron_chestplate", 1, "protection", 2),
                        g("iron_leggings", 1, "protection", 2),
                        multi("iron_boots", 1, "protection", 2, "depth_strider", 2),
                        g("shield", 1), g("cooked_beef", 16), g("golden_apple", 2),
                        potion("potion", 1, "swiftness"))));
        kits.add(new Kit("blinker", "Blinker",
                "Ender pearl skirmisher: pearls to close or break away, a Knockback sword, and chainmail.", List.of(
                        g("ender_pearl", 8), g("iron_sword", 1, "knockback", 1),
                        g("chainmail_helmet", 1, "protection", 2), g("chainmail_chestplate", 1, "protection", 2),
                        g("chainmail_leggings", 1, "protection", 2), g("chainmail_boots", 1, "protection", 2),
                        g("shield", 1), g("cooked_beef", 16), g("golden_apple", 2),
                        potion("splash_potion", 2, "strong_healing"))));
        kits.add(new Kit("lancer", "Lancer",
                "Charging spearman: a Lunge diamond spear to close the gap, an iron sword once it is closed, diamond boots and a shield.", List.of(
                        multi("diamond_spear", 1, "lunge", 3, "sharpness", 3, "unbreaking", 2), g("iron_sword", 1),
                        g("iron_helmet", 1, "protection", 2), g("iron_chestplate", 1, "protection", 2),
                        g("iron_leggings", 1, "protection", 2), g("diamond_boots", 1, "protection", 2),
                        g("shield", 1), g("cooked_beef", 16), g("golden_apple", 2),
                        potion("potion", 1, "swiftness"))));
        kits.add(new Kit("paladin", "Paladin",
                "Fully enchanted diamond set: Protection IV, Unbreaking, and Mending armor with a Sharpness V sword.",
                List.of(
                        multi("diamond_sword", 1, "sharpness", 5, "unbreaking", 3, "mending", 1),
                        multi("diamond_helmet", 1, "protection", 4, "unbreaking", 3, "mending", 1),
                        multi("diamond_chestplate", 1, "protection", 4, "unbreaking", 3, "mending", 1),
                        multi("diamond_leggings", 1, "protection", 4, "unbreaking", 3, "mending", 1),
                        multi("diamond_boots", 1, "protection", 4, "unbreaking", 3, "mending", 1),
                        g("shield", 1, "unbreaking", 3), g("cooked_beef", 16), g("golden_apple", 4),
                        potion("splash_potion", 2, "strong_healing"))));
        return List.copyOf(kits);
    }
}
