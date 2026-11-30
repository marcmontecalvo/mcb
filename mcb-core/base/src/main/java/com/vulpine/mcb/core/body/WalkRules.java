package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What a caller adds to one walk. Every ability (breaking, placing, pillars, bridges, drops, swimming,
 * gaps, ladders, doors) is always on; a caller only names what it owns:
 *
 * @param protectedCells cells the walk never edits
 * @param costlyCells cells the walk may break only at this extra cost (positive, finite)
 * @param keepShut doors, gates and trapdoors the walk leaves as they are
 * @param reserved item id to the count the walk must leave in the inventory
 * @param noFallDamage the walk takes no drop that hurts
 */
public record WalkRules(Set<Cell> protectedCells, Map<Cell, Double> costlyCells, Set<Cell> keepShut,
        Map<String, Integer> reserved, boolean noFallDamage) {
    /** Nothing added: the whole world is free to walk and work through. */
    public static final WalkRules OPEN = new WalkRules(Set.of(), Map.of(), Set.of(), Map.of(), false);

    public WalkRules {
        protectedCells = Collections.unmodifiableSortedSet(new TreeSet<>(protectedCells));
        costlyCells = Collections.unmodifiableSortedMap(new TreeMap<>(costlyCells));
        keepShut = Collections.unmodifiableSortedSet(new TreeSet<>(keepShut));
        reserved = Collections.unmodifiableSortedMap(new TreeMap<>(reserved));
        costlyCells.forEach((cell, cost) -> {
            if (!(cost > 0) || cost.isInfinite()) throw new IllegalArgumentException("cost of " + cell + " must be positive: " + cost);
        });
        reserved.forEach((item, n) -> {
            if (n < 0) throw new IllegalArgumentException("negative reserve for " + item + ": " + n);
        });
    }

    public WalkRules withProtected(Set<Cell> cells) {
        return new WalkRules(cells, costlyCells, keepShut, reserved, noFallDamage);
    }

    public WalkRules withCostly(Map<Cell, Double> cells) {
        return new WalkRules(protectedCells, cells, keepShut, reserved, noFallDamage);
    }

    public WalkRules withKeepShut(Set<Cell> doors) {
        return new WalkRules(protectedCells, costlyCells, doors, reserved, noFallDamage);
    }

    public WalkRules withReserved(Map<String, Integer> items) {
        return new WalkRules(protectedCells, costlyCells, keepShut, items, noFallDamage);
    }

    public WalkRules withNoFallDamage() {
        return new WalkRules(protectedCells, costlyCells, keepShut, reserved, true);
    }
}
