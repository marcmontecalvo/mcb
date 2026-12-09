package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Finds cheap nearby natural blocks a body can dig to gain foothold blocks for bridging or pillaring. */
final class FootholdGrab {
    private static final int RADIUS = 8;
    private static final int MIN_DY = -2;
    private static final int MAX_DY = 3;
    private static final int DEFAULT_BATCH = 4;
    private static final int MAX_GRAB = 24;
    private static final int STACK_SIZE = 64;

    record Candidate(Cell cell, String state, String dropItem, String tool) {}

    private record Ranked(Candidate candidate, boolean reserved, boolean bank, int tier, long distSq) {}

    private FootholdGrab() {}

    /** Spendable foothold blocks currently held (valid foothold full cubes + scaffolding, beyond walk reserves). */
    static int spendable(Inventory held, Map<String, Integer> reserved) {
        BlockTable blocks = BlockTable.vanilla();
        int total = 0;
        for (Map.Entry<String, Integer> e : held.counts().entrySet()) {
            String item = e.getKey();
            if (!item.equals(ItemIds.SCAFFOLDING) && !blocks.foothold(item)) continue;
            total += Math.max(0, e.getValue() - reserved.getOrDefault(item, 0));
        }
        return total;
    }

    /** Target spendable foothold count to reach {@code chest} from {@code feet}. */
    static int targetFor(Cell feet, Cell chest) {
        int climb = Math.max(0, chest.y() - feet.y() - 2);
        return climb > 0 ? Math.min(MAX_GRAB, climb + 2) : DEFAULT_BATCH;
    }

    /**
     * Picks the best nearby safe natural block to dig for a foothold, or null when none can be safely mined or
     * held.
     */
    static Candidate find(WorldView world, Cell feet, Cell chest, Inventory held, WalkRules rules,
                          Predicate<Cell> isProtected, Set<Cell> containers, Set<Cell> skip) {
        if (world == null) return null;
        BlockTable blocks = BlockTable.vanilla();
        Ranked best = null;
        for (int dy = MIN_DY; dy <= MAX_DY; dy++) {
            for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                    if (dx == 0 && dz == 0 && dy < 0) continue; // never mine under own feet
                    Cell c = feet.offset(dx, dy, dz);
                    Ranked r = evaluate(world, blocks, c, feet, chest, held, rules, isProtected, containers, skip);
                    if (r != null && (best == null || compare(r, best) < 0)) best = r;
                }
            }
        }
        return best == null ? null : best.candidate();
    }

    /** Traces downward from a broken foothold block to the cell its drop rests in for entity pickup. */
    static Cell landing(WorldView world, Cell broken) {
        if (world == null) return broken;
        BlockTable blocks = BlockTable.vanilla();
        Cell cur = broken;
        for (int d = 0; d < 4; d++) {
            String down = world.state(cur.offset(0, -1, 0));
            if (down != null && blocks.fullCube(down)) return cur;
            Cell below = cur.offset(0, -1, 0);
            String belowState = world.state(below);
            if (belowState == null || !blocks.replaceable(belowState)) return cur;
            cur = below;
        }
        return cur;
    }

    private static Ranked evaluate(WorldView world, BlockTable blocks, Cell c, Cell feet, Cell chest, Inventory held,
                                   WalkRules rules, Predicate<Cell> isProtected, Set<Cell> containers, Set<Cell> skip) {
        if (skip != null && skip.contains(c)) return null;
        if (c.equals(chest) || (containers != null && containers.contains(c))) return null;
        if (cannotEdit(c, rules, isProtected)) return null;
        String state = world.state(c);
        if (state == null || BlockState.isAir(state)) return null;
        String block = BlockState.name(state);
        String dropItem = dropFor(block);
        int tier = tierOf(block);
        if (dropItem == null || tier < 0 || !blocks.foothold(dropItem)) return null;
        String tool = ChestLids.breakTool(state, held);
        if (tool == null) return null;
        int have = held.count(dropItem);
        if (held.freeSlots() == 0 && (have == 0 || have % STACK_SIZE == 0)) return null;
        if (have < rules.reserved().getOrDefault(dropItem, 0)) return null;
        if (!safeToDig(world, blocks, c, feet, rules, isProtected)) return null;
        boolean reserved = rules.reserved().containsKey(dropItem);
        boolean bank = c.y() >= feet.y();
        return new Ranked(new Candidate(c, state, dropItem, tool), reserved, bank, tier, feet.distanceSquared(c));
    }

    private static boolean cannotEdit(Cell c, WalkRules rules, Predicate<Cell> isProtected) {
        return (isProtected != null && isProtected.test(c))
            || rules.protectedCells().contains(c)
            || rules.others().test(c);
    }

    private static boolean safeToDig(WorldView world, BlockTable blocks, Cell c, Cell feet, WalkRules rules,
                                     Predicate<Cell> isProtected) {
        String self = world.state(c);
        if (self == null || blocks.fluid(self) != BlockTable.Fluid.NONE) return false;
        Cell up = c.offset(0, 1, 0);
        String upState = world.state(up);
        if (upState == null) return false;
        if (!BlockState.isAir(upState)) {
            if (blocks.gravity(upState) || BoxSlots.of(upState) > 0 || !blocks.replaceable(upState)
                || cannotEdit(up, rules, isProtected)) {
                return false;
            }
        }
        for (Face f : Face.values()) {
            Cell n = f.step(c);
            String ns = world.state(n);
            if (ns == null) continue;
            if (blocks.fluid(ns) != BlockTable.Fluid.NONE) return false;
            if (c.equals(blocks.support(ns).cell(n))) return false;
        }
        if (c.y() < feet.y()) {
            String down = world.state(c.offset(0, -1, 0));
            return down != null && blocks.fullCube(down);
        }
        return true;
    }

    private static int compare(Ranked a, Ranked b) {
        return Comparator
            .comparing((Ranked r) -> r.reserved())
            .thenComparing((Ranked r) -> !r.bank())
            .thenComparingInt(Ranked::tier)
            .thenComparingLong(Ranked::distSq)
            .thenComparing(r -> r.candidate().cell())
            .compare(a, b);
    }

    private static String dropFor(String block) {
        return switch (block) {
            case "minecraft:dirt", "minecraft:grass_block", "minecraft:podzol", "minecraft:mycelium" -> "minecraft:dirt";
            case "minecraft:coarse_dirt", "minecraft:rooted_dirt", "minecraft:mud", "minecraft:cobblestone",
                 "minecraft:cobbled_deepslate", "minecraft:netherrack", "minecraft:andesite", "minecraft:diorite",
                 "minecraft:granite", "minecraft:tuff" -> block;
            case "minecraft:stone" -> "minecraft:cobblestone";
            case "minecraft:deepslate" -> "minecraft:cobbled_deepslate";
            default -> null;
        };
    }

    private static int tierOf(String block) {
        return switch (block) {
            case "minecraft:dirt", "minecraft:grass_block", "minecraft:podzol", "minecraft:mycelium",
                 "minecraft:coarse_dirt", "minecraft:rooted_dirt", "minecraft:mud" -> 0;
            case "minecraft:stone", "minecraft:cobblestone", "minecraft:deepslate", "minecraft:cobbled_deepslate",
                 "minecraft:netherrack", "minecraft:andesite", "minecraft:diorite", "minecraft:granite",
                 "minecraft:tuff" -> 1;
            default -> -1;
        };
    }
}
