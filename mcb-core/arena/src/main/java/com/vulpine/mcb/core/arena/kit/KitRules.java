package com.vulpine.mcb.core.arena.kit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * The one rule set for what a kit may hold: catalog membership, counts, potions, enchantment fit, level and conflicts,
 * then the aggregate caps. The caps come from a {@link Limits} profile. Every problem is collected; for a give list
 * the first issue's code is the refusal (the codes the body reports).
 *
 * <p>Order, as the old policy had it: the entry count, then each entry (item, count, potion, enchantments), then the
 * aggregates.
 */
public final class KitRules {
    private KitRules() {}

    public static List<Issue> check(List<GiveEntry> entries, Limits limits) {
        var issues = new ArrayList<Issue>();
        if (entries == null) {
            issues.add(new Issue("bad_request", "The kit has no item list"));
            return issues;
        }
        if (entries.size() > limits.maxGive()) {
            issues.add(new Issue("kit_cap_exceeded",
                    "A " + limits.name() + " holds at most " + limits.maxGive() + " entries"));
        }
        int weapons = 0;
        int arrows = 0;
        int food = 0;
        int goldenApples = 0;
        int potions = 0;
        int windCharges = 0;
        int rockets = 0;
        int pearls = 0;
        int slots = 0;
        var armorSlots = new HashSet<String>();
        var offhandCounts = new HashMap<String, Integer>();

        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            var where = "Item " + (i + 1) + " (" + entry.item() + ")";
            var item = Catalog.item(entry.item());
            if (item == null) {
                issues.add(new Issue("item_not_allowed", where + " is not in the kit catalog"));
                continue;
            }
            var max = entryMax(item, limits);
            if (entry.count() < 1 || entry.count() > max) {
                issues.add(new Issue("kit_cap_exceeded", where + " count must be between 1 and " + max));
            }
            checkPotion(entry, item, where, issues);
            checkEnchantments(entry, item, where, limits, issues);

            slots += (entry.count() + item.maxStack() - 1) / item.maxStack();
            switch (item.group()) {
                case "melee", "ranged" -> weapons += entry.count();
                case "armor" -> {
                    if (!armorSlots.add(item.slot())) {
                        issues.add(new Issue("kit_cap_exceeded", "Only one " + item.slot() + " fits an armor slot"));
                    }
                }
                case "offhand" -> offhandCounts.merge(item.id(), entry.count(), Integer::sum);
                case "ammo" -> arrows += entry.count();
                case "food" -> {
                    if (item.category().equals("golden_apple")) goldenApples += entry.count();
                    else food += entry.count();
                }
                case "potion" -> potions += entry.count();
                case "utility" -> {
                    switch (item.category()) {
                        case "firework_rocket" -> rockets += entry.count();
                        case "ender_pearl" -> pearls += entry.count();
                        default -> windCharges += entry.count();
                    }
                }
                default -> { }
            }
        }

        cap(issues, weapons > limits.maxWeapons(), "Kits may carry at most " + limits.maxWeapons() + " weapons");
        offhandCounts.forEach((id, n) -> cap(issues, n > 1, "Only one " + Catalog.item(id).label() + " fits the offhand"));
        cap(issues, arrows > limits.maxArrows(), "Kits may carry at most " + limits.maxArrows() + " arrows");
        cap(issues, food > limits.maxFood(), "Kits may carry at most " + limits.maxFood() + " food items");
        cap(issues, goldenApples > limits.maxGoldenApples(),
                "Kits may carry at most " + limits.maxGoldenApples() + " golden apples");
        cap(issues, potions > limits.maxPotions(), "Kits may carry at most " + limits.maxPotions() + " potions");
        cap(issues, windCharges > limits.maxWindCharges(),
                "Kits may carry at most " + limits.maxWindCharges() + " wind charges");
        cap(issues, rockets > limits.maxFireworkRockets(),
                "Kits may carry at most " + limits.maxFireworkRockets() + " firework rockets");
        cap(issues, pearls > limits.maxEnderPearls(), "Kits may carry at most " + limits.maxEnderPearls() + " ender pearls");
        cap(issues, limits.countSlots() && slots > limits.maxGive(),
                "The kit needs " + slots + " inventory slots; the most is " + limits.maxGive());
        return issues;
    }

    private static void cap(List<Issue> issues, boolean over, String message) {
        if (over) issues.add(new Issue("kit_cap_exceeded", message));
    }

    /** How many of an item one entry may carry: stackable kinds up to their profile cap, gear exactly one. */
    private static int entryMax(Catalog.Item item, Limits limits) {
        return switch (item.group()) {
            case "ammo" -> limits.ammoEntryMax();
            case "potion" -> limits.potionEntryMax();
            case "utility" -> switch (item.category()) {
                case "firework_rocket" -> Math.min(item.maxStack(), limits.maxFireworkRockets());
                case "ender_pearl" -> Math.min(item.maxStack(), limits.maxEnderPearls());
                default -> limits.windChargeEntryMax();
            };
            case "food" -> item.category().equals("golden_apple") ? limits.goldenAppleEntryMax() : limits.foodEntryMax();
            default -> 1;
        };
    }

    private static void checkPotion(GiveEntry entry, Catalog.Item item, String where, List<Issue> issues) {
        if (item.requiresPotion()) {
            if (entry.potion() == null) {
                issues.add(new Issue("potion_required", where + " needs a potion id"));
            } else if (!Catalog.isPotion(entry.potion())) {
                issues.add(new Issue("potion_not_allowed", where + " potion " + entry.potion() + " is not allowed"));
            }
        } else if (entry.potion() != null) {
            issues.add(new Issue("bad_request", where + " cannot carry a potion"));
        }
    }

    private static void checkEnchantments(GiveEntry entry, Catalog.Item item, String where, Limits limits,
            List<Issue> issues) {
        if (entry.enchantments().isEmpty()) return;
        if (entry.enchantments().size() > limits.maxEnchantments()) {
            issues.add(new Issue("bad_request", where + " may carry at most " + limits.maxEnchantments()
                    + " enchantments"));
            return;
        }
        var seen = new ArrayList<String>();
        for (Map.Entry<String, Integer> e : entry.enchantments().entrySet()) {
            var ench = Catalog.enchant(e.getKey());
            if (ench == null || !ench.categories().contains(item.category())) {
                issues.add(new Issue("incompatible_enchantment", where + " cannot take " + e.getKey()));
                continue;
            }
            if (e.getValue() < 1 || e.getValue() > ench.maxLevel()) {
                issues.add(new Issue("illegal_enchantment_level",
                        where + " " + e.getKey() + " level must be 1 to " + ench.maxLevel()));
            }
            for (var previous : seen) {
                if (ench.conflicts().contains(previous)) {
                    issues.add(new Issue("conflicting_enchantments",
                            where + " cannot combine " + previous + " with " + e.getKey()));
                }
            }
            seen.add(e.getKey());
        }
    }
}
