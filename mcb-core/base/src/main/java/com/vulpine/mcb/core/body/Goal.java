package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.world.Cell;
import java.util.Arrays;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Where {@link Body#goTo} should end. The navigator decides arrival (stance, reach distance,
 * line of sight), never the caller.
 */
public sealed interface Goal {
    /** Stand on one of these cells (the cell the feet are in). */
    record StandOn(SortedSet<Cell> cells) implements Goal {
        public StandOn {
            if (cells.isEmpty()) throw new IllegalArgumentException("stand-on goal needs a cell");
            cells = Collections.unmodifiableSortedSet(new TreeSet<>(cells));
        }
    }

    enum Purpose { BREAK, PLACE, USE }

    /**
     * Stand anywhere from which {@code target} can be broken, placed against or used. The
     * navigator picks the spot: {@code state} is the blockstate being placed (it can change
     * which spots work; null unless PLACE) and {@code avoid} are cells the body must not stand
     * in, such as cells about to be filled.
     */
    record Reach(Cell target, Purpose purpose, String state, Set<Cell> avoid) implements Goal {
        public Reach {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(purpose, "purpose");
            if (purpose == Purpose.PLACE) Objects.requireNonNull(state, "a place goal needs the state");
            else if (state != null) throw new IllegalArgumentException("only a place goal carries a state");
            avoid = Collections.unmodifiableSortedSet(new TreeSet<>(avoid));
        }
    }

    static Goal standOn(Cell... cells) {
        return new StandOn(new TreeSet<>(Arrays.asList(cells)));
    }

    static Goal standOn(Set<Cell> cells) {
        return new StandOn(new TreeSet<>(cells));
    }

    static Goal reachToBreak(Cell target) {
        return reachToBreak(target, Set.of());
    }

    static Goal reachToBreak(Cell target, Set<Cell> avoid) {
        return new Reach(target, Purpose.BREAK, null, avoid);
    }

    static Goal reachToPlace(Cell target, String state) {
        return reachToPlace(target, state, Set.of());
    }

    static Goal reachToPlace(Cell target, String state, Set<Cell> avoid) {
        return new Reach(target, Purpose.PLACE, state, avoid);
    }

    static Goal reachToUse(Cell target) {
        return reachToUse(target, Set.of());
    }

    static Goal reachToUse(Cell target, Set<Cell> avoid) {
        return new Reach(target, Purpose.USE, null, avoid);
    }
}
