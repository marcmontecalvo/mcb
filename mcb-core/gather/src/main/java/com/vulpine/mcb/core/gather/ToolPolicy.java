package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.ItemFacts;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

final class ToolPolicy {
    static final Set<String> KINDS = Set.of("axe", "pickaxe", "shovel", "hoe", "shears");

    record Tool(String item, String kind, int rank, double speed, int durability) {}

    private final GamePack pack;

    ToolPolicy(GamePack pack) {
        this.pack = pack;
    }

    Tool tool(String item) {
        var info = pack.items().tool(item);
        if (info == null) return null;
        int durability = pack.items().durability(item);
        return new Tool(item, info.kind(), rank(info.tier()), info.speed(), durability > 0 ? durability : 1000);
    }

    static int rank(String tier) {
        return switch (tier) {
            case "hand" -> 0;
            case "wood", "gold" -> 1;
            case "stone", "copper" -> 2;
            case "diamond" -> 4;
            case "netherite" -> 5;
            default -> 3;
        };
    }

    static int heldUses(Inventory inv, Tool tool) {
        int known = inv.uses(tool.item()).size();
        return inv.usesLeft(tool.item()) + (inv.count(tool.item()) - known) * tool.durability();
    }

    int harvestRank(String block) {
        for (String tier : pack.drops().harvestTiers()) if (!pack.drops().of(block, tier).isEmpty()) return rank(tier);
        return 99;
    }

    ItemFacts items() { return pack.items(); }

    /** The tool to break a block with, and whether the body can get its drop at all. */
    record Breaking(String tool, boolean able) {}

    Breaking breaking(String block, String minTier, Inventory inventory) {
        return breaking(block, minTier, inventory, List.of());
    }

    /**
     * The same, wearing none of the {@code barred} tools: with no other chosen while a barred one of the block's kind
     * is carried, the bare hand, since a body left to take its best tool would take that one.
     */
    Breaking breaking(String block, String minTier, Inventory inventory, Collection<String> barred) {
        var source = pack.sources().get(block);
        String required = source == null ? null : source.requiresTool();
        String kind = required != null ? required : pack.blocks().of(block).mineable().stream().findFirst().orElse(null);
        int tier = required == null ? Math.max(harvestRank(block), rank(minTier)) : 0;
        String tool = lowest(kind, tier, inventory, barred);
        boolean able = tool != null || required == null && tier <= 0;
        if (tool == null && barred.stream().anyMatch(item -> inventory.count(item) > 0 && isKind(item, kind))) {
            tool = Body.BARE_HAND;
        }
        return new Breaking(tool, able);
    }

    private boolean isKind(String item, String kind) {
        var tool = tool(item);
        return tool != null && tool.kind().equals(kind);
    }

    /**
     * The tool to break with: the lowest tier that harvests, so better tools keep their durability (spec B12). Among
     * tools of that tier the most worn goes first, so fresh ones last: the one whose most worn piece has the smallest
     * fraction of its durability left. A piece whose wear is not known counts as new; names settle the rest.
     */
    String lowest(String kind, int minimum, Inventory inventory) {
        return lowest(kind, minimum, inventory, List.of());
    }

    /** The same, of the tools that are not {@code barred}. */
    String lowest(String kind, int minimum, Inventory inventory, Collection<String> barred) {
        if (kind == null) return null;
        return inventory.counts().keySet().stream().filter(item -> !barred.contains(item)).map(this::tool)
            .filter(Objects::nonNull).filter(t -> t.kind().equals(kind) && t.rank() >= minimum)
            .min(Comparator.comparingInt(Tool::rank).thenComparingDouble(t -> remaining(inventory, t)).thenComparing(Tool::item))
            .map(Tool::item).orElse(null);
    }

    /** The fraction of its durability the most worn known piece of this tool has left; 1 when no piece's wear is known. */
    private static double remaining(Inventory inventory, Tool tool) {
        var uses = inventory.uses(tool.item());
        return uses.isEmpty() ? 1.0 : Math.min(1.0, uses.getLast() / (double) tool.durability());
    }

    String pickaxeFor(int rank) {
        for (String tier : List.of("wooden", "stone", "iron", "diamond", "netherite")) {
            String item = "minecraft:" + tier + "_pickaxe";
            var tool = tool(item);
            if (tool != null && tool.rank() >= rank) return item;
        }
        return null;
    }

    String huntingWeapon(Inventory inventory) {
        if (inventory.has("minecraft:bow", 1) && inventory.counts().keySet().stream()
            .anyMatch(i -> i.equals("minecraft:arrow") || i.equals("minecraft:spectral_arrow") || i.equals("minecraft:tipped_arrow"))) {
            return "minecraft:bow";
        }
        return inventory.counts().keySet().stream().map(ToolPolicy::strike).filter(Objects::nonNull)
            .filter(s -> inventory.uses(s.item()).size() < inventory.count(s.item())
                || inventory.uses(s.item()).getFirst() >= s.wear())
            .min(Comparator.comparingDouble(Strike::killTicks).thenComparingInt(Strike::wear)
                .thenComparing(Strike::damage, Comparator.reverseOrder()).thenComparing(Strike::item, Comparator.reverseOrder()))
            .map(Strike::item).orElse(null);
    }

    private record Strike(String item, double killTicks, int wear, double damage) {}

    // The hunt decision compares time to kill a typical 10-health animal, including the opening crit.
    private static Strike strike(String item) {
        if (item.equals("minecraft:trident")) return new Strike(item, 0, 1, 13.5);
        if (!item.startsWith("minecraft:")) return null;
        String[] name = item.substring("minecraft:".length()).split("_", 2);
        if (name.length != 2) return null;
        int tier = List.of("wooden", "golden", "stone", "copper", "iron", "diamond", "netherite").indexOf(name[0]);
        if (tier < 0) return null;
        double damage;
        double cycle;
        int wear = 1;
        switch (name[1]) {
            case "sword" -> {
                damage = 1.5 * new int[] {4, 4, 5, 5, 6, 7, 8}[tier];
                cycle = 12.5;
            }
            case "axe" -> {
                damage = 1.5 * new int[] {7, 7, 9, 9, 9, 9, 10}[tier];
                cycle = 20 / new double[] {0.8, 1.0, 0.8, 0.8, 0.9, 1.0, 1.0}[tier];
                wear = 2;
            }
            case "spear" -> {
                damage = 1 + Math.floor(5.6 * new double[] {0.7, 0.7, 0.82, 0.82, 0.95, 1.075, 1.2}[tier]);
                cycle = 20;
            }
            default -> { return null; }
        }
        int hits = CostModel.units(10, damage);
        return new Strike(item, (hits - 1) * cycle, hits * wear, damage);
    }
}
