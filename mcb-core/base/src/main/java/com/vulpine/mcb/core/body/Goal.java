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

    /**
     * USE_ABOVE is for a shovel or a hoe, which do nothing to a block clicked on from underneath: the eye is over the foot of the block.
     * USE_FRONT and USE_BACK are for a block that has two sides, a sign: used by a body standing on that side of it.
     * HANG is for what is no block, in the target cell: the block behind it is clicked, on the side the goal's {@code state}
     * names ("west": the block to the east, on its west side).
     * FILL is for the slots of a container that its {@code state} names ("0,1,4"): of a shelf's front each of them has to be seen.
     */
    enum Purpose { BREAK, PLACE, USE, USE_ABOVE, USE_FRONT, USE_BACK, HANG, FILL }

    /**
     * Stand anywhere from which {@code target} can be broken, placed against or used. The
     * navigator picks the spot: {@code state} is the blockstate being placed (it can change
     * which spots work; for HANG the side, for FILL the slots; null for the others), {@code avoid} are cells the body must not stand
     * in, such as cells about to be filled, and {@code distance} is how far from the eye the work may
     * be. A body that reaches less far than that uses its own reach.
     */
    record Reach(Cell target, Purpose purpose, String state, Set<Cell> avoid, double distance) implements Goal {
        public Reach {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(purpose, "purpose");
            if (purpose == Purpose.PLACE || purpose == Purpose.HANG || purpose == Purpose.FILL) {
                Objects.requireNonNull(state, "a place goal needs the state, a hang goal the side, a fill goal the slots");
            } else if (state != null) throw new IllegalArgumentException("only a place, hang or fill goal carries a state");
            avoid = Collections.unmodifiableSortedSet(new TreeSet<>(avoid));
            checkDistance(distance);
        }

        public Reach(Cell target, Purpose purpose, String state, Set<Cell> avoid) {
            this(target, purpose, state, avoid, DEFAULT_REACH);
        }

        /** This goal worked from at most {@code distance} away. */
        public Reach within(double distance) {
            return new Reach(target, purpose, state, avoid, distance);
        }

        private static void checkDistance(double distance) {
            if (!(distance > 0) || Double.isInfinite(distance)) throw new IllegalArgumentException("reach distance must be positive: " + distance);
        }
    }

    /**
     * Stand anywhere from which at least one of {@code targets} can be broken or used: for callers with many
     * equal targets (any ore of this vein, any free furnace), so that one walk finds the cheapest of them. A
     * target that is already gone is no target. PLACE keeps {@link Reach}: each cell has its own state.
     */
    record ReachAny(SortedSet<Cell> targets, Purpose purpose, Set<Cell> avoid, double distance) implements Goal {
        public ReachAny {
            if (targets.isEmpty()) throw new IllegalArgumentException("reach-any goal needs a target");
            if (purpose != Purpose.BREAK && purpose != Purpose.USE) throw new IllegalArgumentException("reach-any is for break and use, not " + purpose);
            targets = Collections.unmodifiableSortedSet(new TreeSet<>(targets));
            avoid = Collections.unmodifiableSortedSet(new TreeSet<>(avoid));
            Reach.checkDistance(distance);
        }

        /** This goal worked from at most {@code distance} away. */
        public ReachAny within(double distance) {
            return new ReachAny(targets, purpose, avoid, distance);
        }

        /** The goal of reaching this one of the targets. */
        public Reach reach(Cell target) {
            if (!targets.contains(target)) throw new IllegalArgumentException("not a target of this goal: " + target);
            return new Reach(target, purpose, null, avoid, distance);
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

    static ReachAny reachToBreakAny(Set<Cell> targets) {
        return reachToBreakAny(targets, Set.of());
    }

    static ReachAny reachToBreakAny(Set<Cell> targets, Set<Cell> avoid) {
        return new ReachAny(new TreeSet<>(targets), Purpose.BREAK, avoid, DEFAULT_REACH);
    }

    static ReachAny reachToUseAny(Set<Cell> targets) {
        return reachToUseAny(targets, Set.of());
    }

    static ReachAny reachToUseAny(Set<Cell> targets, Set<Cell> avoid) {
        return new ReachAny(new TreeSet<>(targets), Purpose.USE, avoid, DEFAULT_REACH);
    }
}
