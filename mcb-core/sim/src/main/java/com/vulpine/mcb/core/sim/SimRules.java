package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;

/**
 * Where a body can stand and what it can reach: the one movement question the simulator asks.
 * The answer must be the same as the real navigator's, so this is meant to be backed by the
 * reach unit ({@code com.vulpine.mcb.core.reach}). Until reach publishes its API the simulator
 * uses {@link BasicRules}; switching is one constructor argument of {@link Simulation}.
 */
public interface SimRules {
    /** A body's feet can be in {@code feet}: support below, feet and head cells passable. */
    boolean standable(WorldView world, Cell feet);

    /** A body can occupy this cell (no collision); unknown (null) cells are never passable. */
    boolean passable(WorldView world, Cell c);

    /**
     * A body standing with its feet in {@code feet} can break / place at / use {@code target}:
     * within {@code distance} and its own reach of the eye, and with line of sight. Returns null when it can,
     * else the failure reason ({@link SimReasons#OUT_OF_REACH} or {@link SimReasons#NO_LINE_OF_SIGHT}).
     */
    String reach(WorldView world, Cell feet, Cell target, Goal.Purpose purpose, double distance);

    /** As above, with the body's whole reach. */
    default String reach(WorldView world, Cell feet, Cell target, Goal.Purpose purpose) {
        return reach(world, feet, target, purpose, Double.MAX_VALUE);
    }
}
