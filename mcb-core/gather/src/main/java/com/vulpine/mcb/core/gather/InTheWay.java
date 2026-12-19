package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;

/**
 * Whether a player stands between an eye and the block it breaks. A blow lands on whoever is on the ray, so a body
 * behind a teammate in a tunnel breaks nothing until they step aside. The ray is taken to the block's middle and the
 * player's box is widened a little, since the blow may go to any visible point of the block.
 */
final class InTheWay {
    /** A player's half width, and the slack for a blow aimed at another point of the block than its middle. */
    private static final double HALF_WIDTH = 0.3, SLACK = 0.2, HEIGHT = 1.8;

    private InTheWay() {}

    /** True when the ray from {@code eye} to the middle of {@code block} goes through the player standing at {@code other}. */
    static boolean crosses(Vec eye, Cell block, Pose other) {
        double[] from = {eye.x(), eye.y(), eye.z()};
        double[] to = {block.x() + 0.5, block.y() + 0.5, block.z() + 0.5};
        double half = HALF_WIDTH + SLACK;
        double[] low = {other.x() - half, other.y() - SLACK, other.z() - half};
        double[] high = {other.x() + half, other.y() + HEIGHT + SLACK, other.z() + half};
        double enter = 0, leave = 1;
        for (int axis = 0; axis < 3; axis++) {
            double d = to[axis] - from[axis];
            if (Math.abs(d) < 1e-9) {
                if (from[axis] < low[axis] || from[axis] > high[axis]) return false;
                continue;
            }
            double a = (low[axis] - from[axis]) / d, b = (high[axis] - from[axis]) / d;
            enter = Math.max(enter, Math.min(a, b));
            leave = Math.min(leave, Math.max(a, b));
            if (enter > leave) return false;
        }
        return true;
    }
}
