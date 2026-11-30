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
    /** How far a survival player reaches, in blocks from the eye; what a reach goal asks for unless told otherwise. */
    double DEFAULT_REACH = 4.5;

    /** Stand on one of these cells (the cell the feet are in). */
    record StandOn(SortedSet<Cell> cells) implements Goal {
        public StandOn {
            if (cells.isEmpty()) throw new IllegalArgumentException("stand-on goal needs a cell");
            cells = Collections.unmodifiableSortedSet(new TreeSet<>(cells));
        }
    }

    /**
     * Stand anywhere within {@code radius} of {@code centre}, measured from cell to cell, and no
     * more than {@code height} cells above or below it (a smaller height than the radius keeps the
     * ground under a platform out). Any spot that holds a body will do.
     */
    record Near(Cell centre, double radius, int height) implements Goal {
        /** Past this, "near" is a journey: name a nearer centre. */
        public static final double MAX_RADIUS = 32;

        public Near {
            Objects.requireNonNull(centre, "centre");
            if (!(radius >= 0 && radius <= MAX_RADIUS)) throw new IllegalArgumentException("near radius out of 0.." + MAX_RADIUS + ": " + radius);
            if (height < 0) throw new IllegalArgumentException("near height < 0: " + height);
        }

        /** A body whose feet are in {@code cell} has arrived. */
        public boolean contains(Cell cell) {
            long dx = cell.x() - (long) centre.x(), dy = cell.y() - (long) centre.y(), dz = cell.z() - (long) centre.z();
            return Math.abs(dy) <= height && dx * dx + dy * dy + dz * dz <= radius * radius;
        }
    }

    enum Purpose { BREAK, PLACE, USE }

    /**
     * Stand anywhere from which {@code target} can be broken, placed against or used. The
     * navigator picks the spot: {@code state} is the blockstate being placed (it can change
     * which spots work; null unless PLACE), {@code avoid} are cells the body must not stand
     * in, such as cells about to be filled, and {@code distance} is how far from the eye the work may
     * be. A body that reaches less far than that uses its own reach.
     */
    record Reach(Cell target, Purpose purpose, String state, Set<Cell> avoid, double distance) implements Goal {
        public Reach {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(purpose, "purpose");
            if (purpose == Purpose.PLACE) Objects.requireNonNull(state, "a place goal needs the state");
            else if (state != null) throw new IllegalArgumentException("only a place goal carries a state");
            avoid = Collections.unmodifiableSortedSet(new TreeSet<>(avoid));
            if (!(distance > 0) || Double.isInfinite(distance)) throw new IllegalArgumentException("reach distance must be positive: " + distance);
        }

        public Reach(Cell target, Purpose purpose, String state, Set<Cell> avoid) {
            this(target, purpose, state, avoid, DEFAULT_REACH);
        }

        /** This goal worked from at most {@code distance} away. */
        public Reach within(double distance) {
            return new Reach(target, purpose, state, avoid, distance);
        }
    }

    static Goal standOn(Cell... cells) {
        return new StandOn(new TreeSet<>(Arrays.asList(cells)));
    }

    static Goal standOn(Set<Cell> cells) {
        return new StandOn(new TreeSet<>(cells));
    }

    static Near near(Cell centre, double radius) {
        return near(centre, radius, (int) Math.ceil(radius));
    }

    static Near near(Cell centre, double radius, int height) {
        return new Near(centre, radius, height);
    }

    static Reach reachToBreak(Cell target) {
        return reachToBreak(target, Set.of());
    }

    static Reach reachToBreak(Cell target, Set<Cell> avoid) {
        return new Reach(target, Purpose.BREAK, null, avoid);
    }

    static Reach reachToPlace(Cell target, String state) {
        return reachToPlace(target, state, Set.of());
    }

    static Reach reachToPlace(Cell target, String state, Set<Cell> avoid) {
        return new Reach(target, Purpose.PLACE, state, avoid);
    }

    static Reach reachToUse(Cell target) {
        return reachToUse(target, Set.of());
    }

    static Reach reachToUse(Cell target, Set<Cell> avoid) {
        return new Reach(target, Purpose.USE, null, avoid);
    }
}
