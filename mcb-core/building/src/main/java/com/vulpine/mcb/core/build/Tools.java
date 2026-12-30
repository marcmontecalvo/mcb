package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.build.rules.States;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Which tools a block needs broken: a block the hand does not harvest (obsidian, stone) drops nothing without the right
 * tool, and the body refuses with {@code wrong_tool}. The question is answered from the reach port, which agrees with
 * what the body accepts, so a tool listed here is one the break will not fail on.
 */
final class Tools {
    private static final List<String> TIERS = List.of("wooden", "stone", "golden", "iron", "diamond", "netherite");
    private static final List<String> KINDS = List.of("pickaxe", "axe", "shovel", "hoe");
    static final String SHEARS = "minecraft:shears";

    private Tools() {}

    /**
     * The lowest-tier carried tool to break {@code state}, {@link Body#BARE_HAND} when hand-harvestable with no
     * matching tool carried, or null when a missing required tool must be refused.
     */
    static String breakTool(WorkReach reach, String state, Inventory inventory) {
        if (state == null) return null;
        if (States.parse(state).name().endsWith("_leaves") && inventory.has(SHEARS, 1)) return SHEARS; // they come off whole
        String tool = reach.lowestTool(state, inventory);
        if (tool != null) return tool;
        return reach.harvests(state, Set.of()) ? Body.BARE_HAND : null;
    }

    /**
     * The tools that harvest the block in this state, the lowest tier first (the cheapest to get); empty when the bare
     * hand does, or the state is unknown.
     */
    static List<String> harvesting(WorkReach reach, String state) {
        if (state == null || reach.harvests(state, Set.of())) return List.of();
        List<String> out = new ArrayList<>();
        for (String tier : TIERS) {
            for (String kind : KINDS) {
                String item = "minecraft:" + tier + "_" + kind;
                if (reach.harvests(state, Set.of(item))) out.add(item);
            }
        }
        if (reach.harvests(state, Set.of(SHEARS))) out.add(SHEARS);
        return out;
    }

    /** The inventory holds one of the tools. */
    static boolean carries(Inventory inventory, List<String> tools) {
        for (String tool : tools) if (inventory.has(tool, 1)) return true;
        return false;
    }
}
