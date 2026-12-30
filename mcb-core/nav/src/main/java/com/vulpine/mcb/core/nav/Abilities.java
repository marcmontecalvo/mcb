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
 * (an item wholly kept back is in neither materials nor reserve: no step places it); windCharges: how many it may throw
 * at its feet to get up a wall; waterBucket: it may land on water it pours; riptide: the level of the trident it
 * may be thrown through water by, 0 for none.
 */
record Abilities(Map<String, Double> breakCosts, Map<String, Double> fallCosts, Map<String, String> tools,
                 List<String> materials, int solids, int scaffolding, Map<String, Integer> reserve,
                 int windCharges, boolean waterBucket, int riptide) {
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

    /** Throws a trident must have left to be ridden: a stretch of river's worth. */
    static final int RIDE_USES = 20;

    Abilities {
        breakCosts = Map.copyOf(breakCosts);
        fallCosts = Map.copyOf(fallCosts);
        tools = Map.copyOf(tools);
        materials = List.copyOf(materials);
    }

    static Abilities of(BlockTable blocks, Inventory inventory, Map<String, Integer> reserved) {
        return of(blocks, inventory, reserved, false);
    }

    /** waterBoils: poured water does not stay where the body is. */
    static Abilities of(BlockTable blocks, Inventory inventory, Map<String, Integer> reserved, boolean waterBoils) {
        Map<String, Double> breaks = new LinkedHashMap<>(), falls = new LinkedHashMap<>();
        Map<String, String> tools = new LinkedHashMap<>();
        Inventory work = without(inventory, reserved);
        for (String block : TERRAIN) {
            String tool = blocks.bestTool(block, work);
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
        return new Abilities(breaks, falls, tools, materials, solids, scaffolding, keep, spare(inventory, reserved, ItemIds.WIND_CHARGE),
            !waterBoils && spare(inventory, reserved, ItemIds.WATER_BUCKET) > 0, riptide(inventory, reserved));
    }

    /** The best Riptide on a trident the body may wear down; one about to break is left whole. */
    private static int riptide(Inventory inventory, Map<String, Integer> reserved) {
        if (spare(inventory, reserved, ItemIds.TRIDENT) == 0) return 0;
        return inventory.stacks().stream().filter(s -> s.item().equals(ItemIds.TRIDENT) && (s.left() == 0 || s.left() > RIDE_USES))
            .mapToInt(s -> s.level(ItemIds.RIPTIDE)).max().orElse(0);
    }

    /** How many of the item the body holds beyond what is kept back for its owner. */
    private static int spare(Inventory inventory, Map<String, Integer> reserved, String item) {
        return Math.max(0, inventory.counts().getOrDefault(item, 0) - reserved.getOrDefault(item, 0));
    }

    /** The inventory less the items of which all are to be left: a tool that is kept for its work digs no way. */
    private static Inventory without(Inventory inventory, Map<String, Integer> reserved) {
        var counts = new LinkedHashMap<>(inventory.counts());
        var uses = new LinkedHashMap<>(inventory.uses());
        if (!counts.entrySet().removeIf(e -> reserved.getOrDefault(e.getKey(), 0) >= e.getValue())) return inventory;
        uses.keySet().retainAll(counts.keySet());
        return new Inventory(counts, inventory.freeSlots(), uses);
    }

    /** A carried item that places as a full cube that stays put and is not worth more than a step. */
    static boolean foothold(BlockTable blocks, String item) {
        return blocks.foothold(item);
    }

    /** The same body where nothing is to be dug or placed; a leap leaves the ground as it was. */
    Abilities onFoot() {
        return new Abilities(Map.of(), Map.of(), tools, List.of(), 0, 0, Map.of(), windCharges, waterBucket, riptide);
    }

    boolean mayBreak() {
        return !breakCosts.isEmpty();
    }

    boolean mayPlace() {
        return solids + scaffolding > 0;
    }
}
