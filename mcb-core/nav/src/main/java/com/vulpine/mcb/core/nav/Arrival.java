package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;

/** Has the body arrived? The navigator decides, never the caller (a motor's DONE only means "route followed"). */
final class Arrival {
    /** Feet resting on a slab or landing after a drop sit a hair off the block line; read them as the cell above it. */
    private static final double FEET_EPSILON = 1e-3;

    private Arrival() { }

    /** A wading body this far over the bed is settling onto it (RouteMotor's supported-stance tolerance). */
    private static final double WADING_SETTLE = 0.2;
    /** A floating body's feet bob this far under its surface stance (RouteMotor's last-point swim tolerance). */
    private static final double SURFACE_BOB = 0.25;

    /**
     * On ground, or in water with the head out (the server often reads a body in water as not
     * grounded; with its head under it is still swimming, not standing there): wading on the bed
     * of a goal cell, or floating at a goal cell's surface stance, feet in it or bobbing just under it.
     */
    static boolean standOn(Goal.StandOn goal, Pose pose, Vitals vitals, RouteGeometry g) {
        Cell feet = new Cell((int) Math.floor(pose.x()), (int) Math.floor(pose.y() + FEET_EPSILON), (int) Math.floor(pose.z()));
        boolean inGoal = goal.cells().contains(feet);
        if (pose.onGround()) return inGoal;
        if (!vitals.inWater() || vitals.eyeInWater()) return false;
        RouteMotor.Point stance = new RouteMotor.Point(feet.x(), feet.y(), feet.z());
        if (inGoal && (g.swimSurface(stance) || (g.standable(stance) && pose.y() - feet.y() <= WADING_SETTLE))) return true;
        Cell above = new Cell(feet.x(), feet.y() + 1, feet.z());
        return goal.cells().contains(above) && above.y() - pose.y() <= SURFACE_BOB
            && g.swimSurface(new RouteMotor.Point(above.x(), above.y(), above.z()));
    }

    /** From the real pose, not a planned stance: the reach unit checks eye position, line and the body's own box. */
    static boolean reach(Goal.Reach goal, Pose pose, Stances stances) {
        return pose.onGround() && stances.reaches(goal, pose);
    }
}
