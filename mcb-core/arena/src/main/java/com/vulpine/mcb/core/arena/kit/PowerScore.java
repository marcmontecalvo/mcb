package com.vulpine.mcb.core.arena.kit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A rough strength number for a kit, shown in the builder and the lobby: weapons, armor, offhand, enchantment points
 * and consumables, a tier, and notes on what bots cannot do well with it. A guide for balance, not a rule.
 */
public record PowerScore(int score, String tier, Map<String, Integer> breakdown, List<String> botNotes) {
    /** The tiers and the highest score each holds (the last has none). */
    public record Tier(String name, Integer maxScore) {}

    public static final List<Tier> TIERS =
            List.of(new Tier("Starter", 44), new Tier("Balanced", 74), new Tier("Heavy", 124), new Tier("Champion", null));

    public static PowerScore of(List<GiveEntry> entries) {
        var melee = new ArrayList<Integer>();
        var ranged = new ArrayList<Integer>();
        int armor = 0;
        int offhand = 0;
        int enchantments = 0;
        int arrows = 0;
        int food = 0;
        int goldenApples = 0;
        int potions = 0;
        boolean goldenCarrot = false;
        boolean fancyArrow = false;
        boolean infinityBow = false;
        boolean crossbow = false;
        boolean mace = false;
        boolean windCharge = false;
        boolean totem = false;
        boolean lingering = false;
        boolean bow = false;

        for (var entry : entries) {
            var item = Catalog.item(entry.item());
            if (item == null) continue;
            for (var e : entry.enchantments().entrySet()) {
                var ench = Catalog.enchant(e.getKey());
                if (ench != null) enchantments += ench.powerPerLevel() * e.getValue();
            }
            switch (item.group()) {
                case "melee" -> {
                    melee.add(item.powerPoints());
                    mace |= item.category().equals("mace");
                }
                case "ranged" -> {
                    ranged.add(item.powerPoints());
                    crossbow |= item.category().equals("crossbow");
                    bow |= item.category().equals("bow");
                    infinityBow |= item.category().equals("bow") && entry.enchantments().containsKey("minecraft:infinity");
                }
                case "armor" -> armor += item.powerPoints();
                case "offhand" -> {
                    offhand += item.powerPoints();
                    totem |= item.category().equals("totem");
                }
                case "ammo" -> {
                    arrows += entry.count();
                    fancyArrow |= !item.id().equals("minecraft:arrow");
                }
                case "food" -> {
                    if (item.category().equals("golden_apple")) {
                        goldenApples += entry.count();
                    } else {
                        food += entry.count();
                        goldenCarrot |= item.id().equals("minecraft:golden_carrot");
                    }
                }
                case "potion" -> {
                    var potion = entry.potion() == null ? "" : entry.potion();
                    boolean strong = potion.contains("strong_") || potion.contains("turtle_master");
                    potions += (strong ? 4 : 3) * entry.count();
                    lingering |= item.id().equals("minecraft:lingering_potion");
                }
                case "utility" -> windCharge |= item.category().equals("wind_charge");
                default -> { }
            }
        }

        int meleePoints = weighted(melee);
        int rangedBase = weighted(ranged);
        int rangedPoints = 0;
        if (rangedBase > 0) {
            rangedPoints = arrows == 0 && !infinityBow
                    ? (int) Math.rint(rangedBase * 0.4)
                    : rangedBase + 2 + (fancyArrow ? 2 : 0);
        }
        int consumables = Math.min(3, (int) Math.rint(food / 16.0 * 3)) + (goldenCarrot ? 1 : 0) + goldenApples * 3 + potions;

        var breakdown = new LinkedHashMap<String, Integer>();
        breakdown.put("melee", meleePoints);
        breakdown.put("ranged", rangedPoints);
        breakdown.put("armor", armor);
        breakdown.put("offhand", offhand);
        breakdown.put("enchantments", enchantments);
        breakdown.put("consumables", consumables);
        int score = breakdown.values().stream().mapToInt(Integer::intValue).sum();

        var notes = new ArrayList<String>();
        if (crossbow) notes.add("Bots have limited crossbow support; humans can use it normally.");
        if (mace && windCharge) {
            notes.add("Bots open with a mace smash on a wind-charge launch, then switch to their sword or axe; "
                    + "with no charges left they swing the mace.");
        } else if (mace) {
            notes.add("Bots swing a mace like a club; add wind charges for the smash opener "
                    + "(they never walk to a ledge for it).");
        } else if (windCharge) {
            notes.add("Wind charges are only thrown by bots carrying a mace.");
        }
        if (totem) notes.add("Totem of Undying triggers automatically in offhand; bots prefer a shield.");
        if (lingering) notes.add("Bots may not optimally throw lingering potions.");
        if ((bow || crossbow) && arrows == 0 && !infinityBow) notes.add("Ranged weapon included without arrows.");
        if (food == 0 && goldenApples == 0) notes.add("No food included; players cannot regenerate hunger naturally.");
        return new PowerScore(score, tierOf(score), Collections.unmodifiableMap(breakdown), List.copyOf(notes));
    }

    /** The best weapon in full plus a quarter of each other, rounded half to even like the old Python round. */
    private static int weighted(List<Integer> points) {
        var sorted = points.stream().sorted(Comparator.reverseOrder()).toList();
        if (sorted.isEmpty()) return 0;
        int total = sorted.get(0);
        for (int i = 1; i < sorted.size(); i++) total += (int) Math.rint(0.25 * sorted.get(i));
        return total;
    }

    static String tierOf(int score) {
        for (var tier : TIERS) {
            if (tier.maxScore() == null || score <= tier.maxScore()) return tier.name();
        }
        return TIERS.get(TIERS.size() - 1).name();
    }
}
