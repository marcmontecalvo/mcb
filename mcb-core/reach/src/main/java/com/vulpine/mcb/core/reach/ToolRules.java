package com.vulpine.mcb.core.reach;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Inventory;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Vanilla mining rules over the pack's tool items: which tools harvest a block and how long a
 * break takes (Player.getDestroySpeed and BlockBehaviour.getDestroyProgress).
 *
 * <p>Simplification: only the mineable kinds (axe, hoe, pickaxe, shovel) make a tool fast or
 * harvesting. Swords on cobweb or bamboo and shears on leaves or wool are treated as the bare
 * hand; enchantments and haste are ignored.
 */
final class ToolRules {
    /** What the block needs: {@code tier} is 0 when no tier tag applies. */
    record Profile(double hardness, boolean needsCorrectTool, int tier, List<String> kinds) {}

    private record Tool(String kind, int tier, double speed, int durability) {}

    private final Map<String, Tool> tools = new HashMap<>();

    ToolRules(JsonObject items) {
        var all = items.has("items") ? items.getAsJsonObject("items") : new JsonObject();
        for (var e : all.entrySet()) {
            var entry = e.getValue().getAsJsonObject();
            if (!entry.has("tool") || entry.get("tool").isJsonNull()) continue;
            var tool = entry.getAsJsonObject("tool");
            int dur = entry.has("durability") && !entry.get("durability").isJsonNull() ? entry.get("durability").getAsInt() : 0;
            tools.put(e.getKey(), new Tool(tool.get("kind").getAsString(), rank(tool.get("tier").getAsString()),
                tool.get("speed").getAsDouble(), dur > 0 ? dur : 1000));
        }
    }

    /** Wood and gold mine the same blocks; copper joined stone's level; shears have no tier. */
    private static int rank(String tier) {
        return switch (tier) {
            case "stone", "copper" -> 1;
            case "iron" -> 2;
            case "diamond" -> 3;
            case "netherite" -> 4;
            default -> 0;
        };
    }

    boolean harvestable(Profile block, String item) {
        if (!block.needsCorrectTool()) return true;
        var tool = tools.get(item);
        return tool != null && block.kinds().contains(tool.kind()) && tool.tier() >= block.tier();
    }

    /** Dig speed against this block: the tool's when it is the right kind, else the hand's 1. */
    private double speed(Profile block, String item) {
        var tool = tools.get(item);
        return tool != null && block.kinds().contains(tool.kind()) ? tool.speed() : 1.0;
    }

    int breakTicks(Profile block, String item, boolean onGround, boolean inWater) {
        if (block.hardness() < 0) return -1;
        if (block.hardness() == 0) return 0;
        double speed = speed(block, item);
        if (inWater) speed *= 0.2;
        if (!onGround) speed *= 0.2;
        double damage = speed / block.hardness() / (harvestable(block, item) ? 30 : 100);
        if (damage >= 1) return 0;
        // the epsilon keeps an exact 1/damage (0.1 -> 10) from rounding up to the next tick
        return (int) Math.ceil(1 / damage - 1e-9);
    }

    /** Harvesting first, then speed; null when no carried tool beats the bare hand. */
    String best(Profile block, Inventory inventory) {
        boolean handHarvests = harvestable(block, null);
        String best = null;
        boolean bestHarvests = handHarvests;
        double bestSpeed = 1.0;
        // counts iterate sorted by item id, so a strict improvement keeps ties deterministic
        for (String item : inventory.counts().keySet()) {
            if (!tools.containsKey(item)) continue;
            boolean harvests = harvestable(block, item);
            double speed = speed(block, item);
            boolean better = harvests != bestHarvests ? harvests : speed > bestSpeed;
            if (better) {
                best = item;
                bestHarvests = harvests;
                bestSpeed = speed;
            }
        }
        return best;
    }

    /**
     * Lowest tier of the matching kind that harvests the block; most worn first within that tier (then item id).
     * Null when unbreakable, instant-break without a required tool, or no carried tool matches.
     */
    String lowest(Profile block, Inventory inventory) {
        if (block.hardness() < 0 || (block.hardness() == 0 && !block.needsCorrectTool())) return null;
        if (block.kinds().isEmpty()) return block.needsCorrectTool() ? best(block, inventory) : null;
        String chosen = null;
        int chosenTier = Integer.MAX_VALUE;
        double chosenRemaining = Double.MAX_VALUE;
        // counts iterate sorted by item id, so strict comparison keeps item id asc as final tie-break
        for (String item : inventory.counts().keySet()) {
            Tool t = tools.get(item);
            if (t == null || !block.kinds().contains(t.kind()) || !harvestable(block, item)) continue;
            double rem = remaining(inventory, item, t.durability());
            boolean better = t.tier() != chosenTier ? t.tier() < chosenTier : rem < chosenRemaining;
            if (better) {
                chosen = item;
                chosenTier = t.tier();
                chosenRemaining = rem;
            }
        }
        return chosen;
    }

    private static double remaining(Inventory inventory, String item, int durability) {
        var uses = inventory.uses(item);
        return uses.isEmpty() ? 1.0 : Math.min(1.0, uses.getLast() / (double) durability);
    }
}
