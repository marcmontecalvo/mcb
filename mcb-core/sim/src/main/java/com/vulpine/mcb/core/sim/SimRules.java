package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;

/**
 * Scenario queries backed by the same geometry and reach checks as the navigator.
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
