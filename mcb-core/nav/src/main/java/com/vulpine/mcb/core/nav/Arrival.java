package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.function.Predicate;

/** Has the body arrived? The navigator decides, never the caller (a motor's DONE only means "route followed"). */
final class Arrival {
    /** Feet resting on a slab or landing after a drop sit a hair off the block line; read them as the cell above it. */
    private static final double FEET_EPSILON = 1e-3;

    private Arrival() { }

    /** A wading body this far over the bed is settling onto it (RouteMotor's supported-stance tolerance). */
    private static final double WADING_SETTLE = 0.2;
    /** A floating body's feet bob this far under its surface stance (RouteMotor's last-point swim tolerance). */
    private static final double SURFACE_BOB = 0.25;

    /** Vertical leeway around an underwater submerged stance (RouteMotor's dive completion band). */
    private static final double SUBMERGED_Y_TOL = 0.4;
    /** Slower than this along the ground, a body is as good as at rest: it slides on by a centimetre or two. */
    private static final double REST_SPEED = 0.01;

    /** Still sliding: where it is now is not where it will stand. */
    static boolean moving(Condition body) {
        return Math.hypot(body.vx(), body.vz()) > REST_SPEED;
    }

    /** The cell the feet are in. */
    static Cell feet(Pose pose) {
        return new Cell((int) Math.floor(pose.x()), (int) Math.floor(pose.y() + FEET_EPSILON), (int) Math.floor(pose.z()));
    }

    /** Horizontal distance from the centre of the cell the feet are in. */
    static double offCentre(Pose pose) {
        Cell c = feet(pose);
        return Math.hypot(pose.x() - c.x() - 0.5, pose.z() - c.z() - 0.5);
    }

    /**
     * On ground in a goal cell, or in water: wading on the bed or floating at the surface with the head out,
     * or at a genuinely submerged goal stance underwater with head still wet.
     */
    static boolean stands(Predicate<Cell> goal, Pose pose, Condition body, RouteGeometry g) {
        Cell feet = feet(pose);
        boolean inGoal = goal.test(feet);
        if (pose.onGround()) return inGoal || goal.test(feet.offset(0, -1, 0)) && onRim(pose, feet, g);
        if (!body.inWater()) return false;
        RouteMotor.Point stance = new RouteMotor.Point(feet.x(), feet.y(), feet.z());
        if (body.eyeInWater()) {
            if (inGoal && pose.y() - feet.y() <= SUBMERGED_Y_TOL
                && g.submergedStance(stance) && g.eyeUnderwater(feet.x(), feet.y(), feet.z())) return true;
            Cell above = new Cell(feet.x(), feet.y() + 1, feet.z());
            return goal.test(above) && above.y() - pose.y() <= SUBMERGED_Y_TOL
                && g.submergedStance(new RouteMotor.Point(above.x(), above.y(), above.z()))
                && g.eyeUnderwater(above.x(), above.y(), above.z());
        }
        if (inGoal && (g.swimSurface(stance) || (g.standable(stance) && pose.y() - feet.y() <= WADING_SETTLE))) return true;
        Cell above = new Cell(feet.x(), feet.y() + 1, feet.z());
        return goal.test(above) && above.y() - pose.y() <= SURFACE_BOB
            && g.swimSurface(new RouteMotor.Point(above.x(), above.y(), above.z()));
    }

    /** On the rim of a hopper, a little off its middle: the stance is its bowl, and no step into that is needed. */
    private static boolean onRim(Pose pose, Cell feet, RouteGeometry g) {
        return Math.abs(pose.y() - feet.y()) <= FEET_EPSILON && g.standable(new RouteMotor.Point(feet.x(), feet.y() - StartNode.HOPPER_RIM, feet.z()));
    }

    /** From the real pose, not a planned stance: the reach unit checks eye position, line and the body's own box. */
    static boolean reach(Goal goal, Pose pose, Stances stances) {
        return reach(goal, pose, Condition.STILL, stances);
    }

    /** Underwater BREAK/USE may settle while swimming; PLACE still requires ground footing. */
    static boolean reach(Goal goal, Pose pose, Condition body, Stances stances) {
        boolean place = goal instanceof Goal.Reach r && r.purpose() == Goal.Purpose.PLACE;
        boolean footed = pose.onGround() || (!place && body.inWater());
        return footed && !stances.served(goal, pose).isEmpty();
    }
}
