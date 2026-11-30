package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;

/**
 * Only what a caller restricts. A walk has every ability on (break, place what the body carries,
 * pillar, bridge, drops its health allows, jump, swim, climb, open doors); what the body can do is
 * derived each plan from the world and the inventory ({@link Abilities}), never named here.
 * protectedCells are never edited; costlyCells may be broken at an extra cost (built blocks);
 * keepShut doors are never opened; reserved is item -> count the task keeps for itself (only the
 * excess is spendable as a foothold); noFallDamage forbids every drop that would hurt.
 */
public record NavPolicy(Set<Cell> protectedCells, Map<Cell, Double> costlyCells, Set<Cell> keepShut,
                        Map<String, Integer> reserved, boolean noFallDamage) {
    public static final String SCAFFOLDING = "minecraft:scaffolding";
    /** Nothing protected, nothing reserved, damaging drops allowed. */
    public static final NavPolicy OPEN = new NavPolicy(Set.of(), Map.of(), Set.of(), Map.of(), false);

    public NavPolicy {
        protectedCells = Set.copyOf(protectedCells);
        costlyCells = Map.copyOf(costlyCells);
        keepShut = Set.copyOf(keepShut);
        reserved = Map.copyOf(reserved);
        reserved.forEach((item, n) -> {
            if (n < 0) throw new IllegalArgumentException("reserve < 0 for " + item + ": " + n);
        });
    }

    public NavPolicy withProtected(Set<Cell> cells) {
        return new NavPolicy(cells, costlyCells, keepShut, reserved, noFallDamage);
    }

    public NavPolicy withReserved(Map<String, Integer> items) {
        return new NavPolicy(protectedCells, costlyCells, keepShut, items, noFallDamage);
    }

    public NavPolicy withNoFallDamage(boolean forbid) {
        return new NavPolicy(protectedCells, costlyCells, keepShut, reserved, forbid);
    }
}
