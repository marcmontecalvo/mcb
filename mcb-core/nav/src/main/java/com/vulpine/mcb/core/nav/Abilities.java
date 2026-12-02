package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.item.TerrainBlocks;
import com.vulpine.mcb.core.reach.BlockTable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a body can do to the world on a walk, read from the world's block table and its own
 * inventory at every plan. The caller never lists abilities: it only names what it owns with its
 * {@link com.vulpine.mcb.core.body.WalkRules}. breakCosts: natural-terrain block -> ticks to cut one (the best carried tool,
 * or the hand); fallCosts: the same for gravity blocks, which add the settle time of what drops
 * after a cut; tools: block -> the carried tool that cuts it best (absent = hand); materials:
 * items the walk may place as footholds, most spendable first; solids / scaffolding: how many of
 * each it may spend; reserve: how many of each item it may spend are kept back for the owner
 * (an item wholly kept back is in neither materials nor reserve: no step places it).
 */
record Abilities(Map<String, Double> breakCosts, Map<String, Double> fallCosts, Map<String, String> tools,
                 List<String> materials, int solids, int scaffolding, Map<String, Integer> reserve) {
    /**
     * The blocks a walk may cut through: {@link TerrainBlocks#BREAKABLE}, the one list the step motor's tool table is
     * built from too (see there for why it reaches past natural terrain).
     */
    static final List<String> TERRAIN = TerrainBlocks.BREAKABLE;

    /** Baritone blockBreakAdditionalPenalty (Python BREAK_EXTRA_TICKS). */
    static final double BREAK_EXTRA_TICKS = 2.0;
    /** Measured: re-aiming at each further block of a step (Python BREAK_AIM_TICKS). */
    static final double BREAK_AIM_TICKS = 6.0;
    /** Time for the gravity blocks above a cut to settle (Python planner_values.FALL_SETTLE_TICKS). */
    static final double FALL_SETTLE_TICKS = 17;

    /**
     * Blocks that are full cubes but must never become footholds: containers and stations hold
     * the body's or a job's goods, TNT and magma hurt, spawners and command blocks are not
     * for building, and ores and metal blocks are worth more than a step.
     */
    private static final Set<String> NOT_FOOTHOLDS = Set.of(
        "minecraft:chest", "minecraft:trapped_chest", "minecraft:ender_chest", "minecraft:barrel",
        "minecraft:crafting_table", "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker",
        "minecraft:smithing_table", "minecraft:cartography_table", "minecraft:fletching_table", "minecraft:loom",
        "minecraft:tnt", "minecraft:magma_block", "minecraft:bookshelf", "minecraft:chiseled_bookshelf",
        "minecraft:jukebox", "minecraft:note_block", "minecraft:dispenser", "minecraft:dropper",
        "minecraft:observer", "minecraft:spawner", "minecraft:trial_spawner", "minecraft:vault",
        "minecraft:command_block", "minecraft:chain_command_block", "minecraft:repeating_command_block",
        "minecraft:lodestone", "minecraft:respawn_anchor", "minecraft:beacon", "minecraft:ancient_debris",
        "minecraft:diamond_block", "minecraft:emerald_block", "minecraft:gold_block", "minecraft:iron_block",
        "minecraft:netherite_block", "minecraft:lapis_block", "minecraft:redstone_block", "minecraft:coal_block",
        "minecraft:amethyst_block");

    Abilities {
        breakCosts = Map.copyOf(breakCosts);
        fallCosts = Map.copyOf(fallCosts);
        tools = Map.copyOf(tools);
        materials = List.copyOf(materials);
    }

    static Abilities of(BlockTable blocks, Inventory inventory, Map<String, Integer> reserved) {
        Map<String, Double> breaks = new LinkedHashMap<>(), falls = new LinkedHashMap<>();
        Map<String, String> tools = new LinkedHashMap<>();
        for (String block : TERRAIN) {
            String tool = blocks.bestTool(block, inventory);
            int ticks = blocks.breakTicks(block, tool, true, false);
            if (ticks < 0) continue;
            int cut = Math.max(1, ticks);
            breaks.put(block, cut + BREAK_EXTRA_TICKS + BREAK_AIM_TICKS);
            if (tool != null) tools.put(block, tool);
            if (blocks.gravity(block)) falls.put(block, cut + BREAK_EXTRA_TICKS + FALL_SETTLE_TICKS);
        }
        Map<String, Integer> spendable = new LinkedHashMap<>();
        Map<String, Integer> keep = new LinkedHashMap<>();
        int scaffolding = 0;
        for (Map.Entry<String, Integer> e : inventory.counts().entrySet()) {
            String item = e.getKey();
            boolean scaffold = item.equals(ItemIds.SCAFFOLDING);
            if (!scaffold && !foothold(blocks, item)) continue;
            int kept = Math.min(e.getValue(), reserved.getOrDefault(item, 0));
            int spend = e.getValue() - kept;
            if (spend <= 0) continue;
            if (kept > 0) keep.put(item, kept);
            if (scaffold) scaffolding = spend;
            else spendable.put(item, spend);
        }
        List<String> materials = new ArrayList<>(spendable.keySet());
        // The stack we hold most of goes first so one stack runs out last.
        materials.sort(Comparator.comparingInt((String m) -> -spendable.get(m)).thenComparing(Comparator.naturalOrder()));
        int solids = spendable.values().stream().mapToInt(Integer::intValue).sum();
        return new Abilities(breaks, falls, tools, materials, solids, scaffolding, keep);
    }

    /** A carried item that places as a full cube that stays put and is not worth more than a step. */
    static boolean foothold(BlockTable blocks, String item) {
        if (!blocks.known(item) || !blocks.fullCube(item) || blocks.gravity(item)) return false;
        if (NOT_FOOTHOLDS.contains(item)) return false;
        return !(item.endsWith("shulker_box") || item.endsWith("_ore") || item.contains("raw_") || item.contains("copper"));
    }

    boolean mayBreak() {
        return !breakCosts.isEmpty();
    }

    boolean mayPlace() {
        return solids + scaffolding > 0;
    }
}
