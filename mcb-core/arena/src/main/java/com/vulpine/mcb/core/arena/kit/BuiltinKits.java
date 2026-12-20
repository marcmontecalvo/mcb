package com.vulpine.mcb.core.arena.kit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The four read-only class kits every library starts with. */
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
        return List.copyOf(kits);
    }
}
