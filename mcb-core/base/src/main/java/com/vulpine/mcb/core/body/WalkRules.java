package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * What a caller adds to one walk. Every ability (breaking, placing, pillars, bridges, drops, swimming,
 * gaps, ladders, doors) is always on; a caller only names what it owns:
 *
 * @param protectedCells cells the walk never edits; {@link FixedCells} are kept as they are, any other set is copied
 * @param costlyCells cells the walk may break only at this extra cost (positive, finite)
 * @param keepShut doors, gates and trapdoors the walk leaves as they are
 * @param reserved item id to the count the walk must leave in the inventory
 * @param noFallDamage the walk takes no drop that hurts
 * @param others cells somebody else owns at the moment it is asked: the walk asks for every plan and every edit
 * @param purpose what the walk is for (pickup, chest, build...), carried on its events; empty when untagged
 * @param onFootFirst a way that needs no edit is looked for before one that may have some: for one of many bodies on a wide
 *     site, where the search that prices every edit took half of the server's time
 * @param portals nether portal cells the walk may step into; every other one is a wall to it, but the one the body
 *     stands in as the walk starts. Fixed as {@code protectedCells} are
 */
public record WalkRules(Set<Cell> protectedCells, Map<Cell, Double> costlyCells, Set<Cell> keepShut,
        Map<String, Integer> reserved, boolean noFallDamage, Predicate<Cell> others, String purpose, boolean onFootFirst,
        Set<Cell> portals) {
    private static final Predicate<Cell> NOBODY = cell -> false;

    /** Nothing added: the whole world is free to walk and work through. */
    public static final WalkRules OPEN = new WalkRules(Set.of(), Map.of(), Set.of(), Map.of(), false);

    public WalkRules {
        protectedCells = FixedCells.copyOf(protectedCells);
        costlyCells = Collections.unmodifiableSortedMap(new TreeMap<>(costlyCells));
        keepShut = Collections.unmodifiableSortedSet(new TreeSet<>(keepShut));
        reserved = Collections.unmodifiableSortedMap(new TreeMap<>(reserved));
        Objects.requireNonNull(others, "others");
        Objects.requireNonNull(purpose, "purpose");
        portals = FixedCells.copyOf(portals);
        costlyCells.forEach((cell, cost) -> {
            if (!(cost > 0) || cost.isInfinite()) throw new IllegalArgumentException("cost of " + cell + " must be positive: " + cost);
        });
        reserved.forEach((item, n) -> {
            if (n < 0) throw new IllegalArgumentException("negative reserve for " + item + ": " + n);
        });
    }

    /** With nobody else's cells to leave alone. */
    public WalkRules(Set<Cell> protectedCells, Map<Cell, Double> costlyCells, Set<Cell> keepShut,
            Map<String, Integer> reserved, boolean noFallDamage) {
        this(protectedCells, costlyCells, keepShut, reserved, noFallDamage, NOBODY, "", false, Set.of());
    }

    /** The {@link #protectedCells}, to ask without making a cell. */
    public FixedCells fixed() {
        return (FixedCells) protectedCells;
    }

    public WalkRules withProtected(Set<Cell> cells) {
        return new WalkRules(cells, costlyCells, keepShut, reserved, noFallDamage, others, purpose, onFootFirst, portals);
    }

    public WalkRules withCostly(Map<Cell, Double> cells) {
        return new WalkRules(protectedCells, cells, keepShut, reserved, noFallDamage, others, purpose, onFootFirst, portals);
    }

    public WalkRules withKeepShut(Set<Cell> doors) {
        return new WalkRules(protectedCells, costlyCells, doors, reserved, noFallDamage, others, purpose, onFootFirst, portals);
    }

    public WalkRules withReserved(Map<String, Integer> items) {
        return new WalkRules(protectedCells, costlyCells, keepShut, items, noFallDamage, others, purpose, onFootFirst, portals);
    }

    public WalkRules withNoFallDamage() {
        return new WalkRules(protectedCells, costlyCells, keepShut, reserved, true, others, purpose, onFootFirst, portals);
    }

    /** Somebody else's cells are named at all: false for the default, so a walk with none has nothing to attribute to. */
    public boolean hasOthers() {
        return others != NOBODY;
    }

    /** The same rules with nobody else's cells to leave alone: the relaxed search that tells whose cells are the cause. */
    public WalkRules withoutOthers() {
        return withOthers(NOBODY);
    }

    public WalkRules withOthers(Predicate<Cell> owned) {
        return new WalkRules(protectedCells, costlyCells, keepShut, reserved, noFallDamage, owned, purpose, onFootFirst, portals);
    }

    /** The same rules for another purpose: what the walk is for, carried on every event it emits. */
    public WalkRules withPurpose(String what) {
        return new WalkRules(protectedCells, costlyCells, keepShut, reserved, noFallDamage, others, what, onFootFirst, portals);
    }

    public WalkRules withOnFootFirst() {
        return new WalkRules(protectedCells, costlyCells, keepShut, reserved, noFallDamage, others, purpose, true, portals);
    }

    public WalkRules withPortals(Set<Cell> cells) {
        return new WalkRules(protectedCells, costlyCells, keepShut, reserved, noFallDamage, others, purpose, onFootFirst, cells);
    }

    /** The {@link #protectedCells} and these. */
    public WalkRules alsoProtecting(Set<Cell> cells) {
        if (protectedCells.containsAll(cells)) return this;
        Set<Cell> both = new TreeSet<>(protectedCells);
        both.addAll(cells);
        return withProtected(both);
    }
}
