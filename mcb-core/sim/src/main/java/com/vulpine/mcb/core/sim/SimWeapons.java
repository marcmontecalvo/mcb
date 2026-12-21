package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.item.ItemFacts;
import java.util.Map;

/**
 * What a blow with an item does, from the game's attack attributes (tiers and item classes of 26.3: the pack holds
 * none): damage of a full-strength hit, ticks between full-strength hits and the wear of one. Crits are not simulated.
 */
final class SimWeapons {
    private SimWeapons() {}

    private static final double[] HAND = {1, 4};
    /** A tier's attack damage bonus. */
    private static final Map<String, Integer> BONUS = Map.of("wood", 0, "gold", 0, "stone", 1, "copper", 1, "iron", 2, "diamond", 3, "netherite", 4);
    private static final Map<String, double[]> AXES = Map.of("wood", new double[] {7, .8}, "gold", new double[] {7, 1}, "stone", new double[] {9, .8},
        "copper", new double[] {9, .8}, "iron", new double[] {9, .9}, "diamond", new double[] {9, 1}, "netherite", new double[] {10, 1});

    /** The mace: 6 damage, one swing every 33.3 ticks; it smashes only after a fall of more than {@link #SMASH_MIN_FALL}. */
    static final String MACE = "minecraft:mace";
    static final double SMASH_MIN_FALL = 1.5;
    static final String WIND_CHARGE = "minecraft:wind_charge";
    /** A charge popped at the feet at the top of a jump: the body's peak above where it started (the planning figure of the lift table). */
    static final double WIND_PEAK = 7;

    /** What a fall of this many blocks adds to the mace's blow (4 a block to 3, 2 to 8, then 1), 0 when it is too short. */
    static double smashBonus(double fall) {
        if (fall <= SMASH_MIN_FALL) return 0;
        if (fall <= 3) return 4 * fall;
        if (fall <= 8) return 12 + 2 * (fall - 3);
        return 22 + (fall - 8);
    }

    /** Damage and attacks per second of an item (null: the hand). */
    private static double[] attack(String item) {
        if (MACE.equals(item)) return new double[] {6, .6};
        ItemFacts.Tool tool = item == null ? null : ItemFacts.vanilla().tool(item);
        if (tool == null) return HAND;
        int bonus = BONUS.getOrDefault(tool.tier(), 0);
        return switch (tool.kind()) {
            case "sword" -> new double[] {4 + bonus, 1.6};
            case "axe" -> AXES.getOrDefault(tool.tier(), AXES.get("wood"));
            case "pickaxe" -> new double[] {2 + bonus, 1.2};
            case "shovel" -> new double[] {2.5 + bonus, 1};
            default -> HAND;
        };
    }

    /** Damage of a hit this many ticks after the last one. */
    static double damage(String item, int ticksSince) {
        double strength = strength(item, ticksSince);
        return attack(item)[0] * (.2 + strength * strength * .8);
    }

    /** How charged a blow is, 0 to 1. */
    static double strength(String item, int ticksSince) {
        return Math.clamp((ticksSince + .5) / (20 / attack(item)[1]), 0, 1);
    }

    /** Uses one hit costs: a weapon one, a tool two. */
    static int wear(String item) {
        if (MACE.equals(item)) return 1;
        ItemFacts.Tool tool = item == null ? null : ItemFacts.vanilla().tool(item);
        if (tool == null || tool.kind().equals("shears")) return 0;
        return tool.kind().equals("sword") ? 1 : 2;
    }

    /** BodyEntity.bestWeapon: the sword with the most durability, else such an axe; null for the hand. */
    static String best(SimInventory items) {
        String best = null;
        int bestScore = 0;
        for (String item : items.contents().keySet()) {
            String kind = SimItems.toolClass(item);
            int durability = ItemFacts.vanilla().durability(item);
            int score = kind.equals("sword") ? 100_000 + durability : kind.equals("axe") ? durability + 1 : 0;
            if (score <= bestScore) continue;
            best = item;
            bestScore = score;
        }
        return best;
    }
}
