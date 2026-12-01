package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;

/** Turning toward a point, at most 45 degrees a tick like every motor of the mod. */
record Aim(double turn, double tilt, boolean on) {
    private static final double MAX = 45, ALIGNED = 2;

    static Aim at(PlayerPhysics p, double pitch, Vec point) {
        double dx = point.x() - p.x(), dy = point.y() - p.y() - PlayerPhysics.EYE, dz = point.z() - p.z();
        double turn = turnTo(p, dx, dz), tilt = -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))) - pitch;
        return new Aim(clamp(turn), clamp(tilt), Math.abs(turn) < ALIGNED && Math.abs(tilt) < ALIGNED);
    }

    /** Degrees to turn to look along (dx, dz). */
    static double turnTo(PlayerPhysics p, double dx, double dz) {
        double degrees = Math.toDegrees(Math.atan2(-dx, dz)) - p.yaw();
        return ((degrees + 180) % 360 + 360) % 360 - 180;
    }

    static double clamp(double degrees) {
        return Math.clamp(degrees, -MAX, MAX);
    }
}
