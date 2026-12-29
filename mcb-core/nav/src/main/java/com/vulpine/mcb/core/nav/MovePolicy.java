package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.Leap;
/**
 * Movement the motors may use on one order. Abilities are always on (project rule); only
 * sprint depends on the body (food) and maxDrop is only the landing-scan depth: the motor itself
 * stops a fall that would leave the body under the health floor.
 */
public record MovePolicy(boolean diagonals, boolean sprint, boolean shapes, int maxDrop, int maxGap,
                         boolean swim, boolean climb) {
    /** The deepest landing scan: health, not this number, decides whether a drop is taken. */
    public static final int MAX_DROP = com.vulpine.mcb.body.RoutePlanner.LANDING_MAX;

    public MovePolicy {
        if (maxDrop < 0 || maxDrop > MAX_DROP) throw new IllegalArgumentException("max drop out of 0.." + MAX_DROP + ": " + maxDrop);
        if (maxGap < 0 || maxGap > com.vulpine.mcb.body.Leap.GAP_MAX) throw new IllegalArgumentException("max gap out of 0.." + com.vulpine.mcb.body.Leap.GAP_MAX + ": " + maxGap);
    }
}
