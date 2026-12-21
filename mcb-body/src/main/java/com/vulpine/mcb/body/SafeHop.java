package com.vulpine.mcb.body;

import com.vulpine.mcb.body.CritForecast.Hop;
import java.util.EnumSet;
import java.util.Set;

/**
 * Whether a hop comes down on safe ground (pure, checked by SafeHopTest). A sprint jump carries the body three to five
 * blocks, and its run-up carries it on past the landing, so the next cell being safe says nothing about where it ends:
 * this flies the hop tick by tick over the terrain, with the physics of CritForecast.body, its walls, ceilings, steps
 * and drops, up to the end of the slide after it. The body keeps the ground it has under it at every tick, not only at
 * the landing: a strike turns the keys round in the air, and it may come down anywhere along the way.
 */
final class SafeHop {
    private SafeHop() {}

    private static final double HEIGHT = 1.8;
    /** Vanilla's step height: a body on the ground walks up this much. */
    private static final double STEP = .6;
    /** Slower than this it has stopped, blocks a tick. */
    private static final double STILL = .01;
    /** No hop over ground within FightLogic.MAX_DROP lasts this long. */
    private static final int LONGEST = 80;

    /** The hops from this pose along (dx, dz) that come down safely; forward ones only where `ahead`, back ones where `behind`. */
    static Set<Hop> hops(RouteGeometry geometry, RouteMotor.Pose pose, double dx, double dz, boolean ahead, boolean behind) {
        var safe = EnumSet.noneOf(Hop.class);
        double length = Math.max(1e-9, Math.hypot(dx, dz));
        for (var hop : Hop.values()) {
            if (hop.forward > 0 && !ahead || hop.forward < 0 && !behind) continue;
            if (lands(geometry, pose.x(), pose.y(), pose.z(), pose.vx(), pose.vz(), dx / length, dz / length, hop.forward, hop.sprint))
                safe.add(hop);
        }
        return safe;
    }

    /**
     * Whether a body at (x, y, z) on the ground, its stored velocity (vx, vz), that jumps now with these keys along the
     * unit line (ux, uz) has safe ground under it all the way until it stands still.
     */
    static boolean lands(RouteGeometry geometry, double x, double y, double z, double vx, double vz, double ux, double uz,
                         double forward, boolean sprint) {
        double lowest = y - FightLogic.MAX_DROP;
        double vy = CritForecast.JUMP;
        int firm = Math.max(1, geometry.footing(x, z, y, lowest).corners());  // on a lip it may go along it or off it, not further out
        boolean ground = true, landed = false;
        boolean burning = geometry.touchesHazard(x, z, y, y + HEIGHT);  // out of what it stands in is a way too
        for (int tick = 0; tick < LONGEST; tick++) {
            // the keys: with the ground's thrust on the jump tick, the air's after it; let go once down (the next tick steers anew)
            double thrust = 0;
            if (tick == 0) thrust = forward * (sprint ? CritForecast.SPRINT : CritForecast.WALK) * CritForecast.INPUT + (sprint ? CritForecast.SPRINT_JUMP : 0);
            else if (!landed) thrust = forward * (sprint ? CritForecast.AIR_SPRINT : CritForecast.AIR_WALK) * CritForecast.INPUT;
            vx += thrust * ux; vz += thrust * uz;
            boolean grip = ground;  // the drag is the one of the ground it moved off
            // up or down first, then across
            if (vy > 0) {
                double up = rise(geometry, x, y, z, vy);
                y += up;
                if (up < vy) vy = 0;
                ground = false;
            } else {
                double floor = geometry.footing(x, z, y, lowest).floor();
                ground = y + vy <= floor;
                y = ground ? floor : y + vy;
                if (ground) { landed = true; vy = 0; }
            }
            if (!Double.isFinite(y)) return false;
            if (fits(geometry, x + vx, y, z)) x += vx;
            else if (ground && fits(geometry, x + vx, y + STEP, z)) { x += vx; y += STEP; }
            else vx = 0;
            if (fits(geometry, x, y, z + vz)) z += vz;
            else if (ground && fits(geometry, x, y + STEP, z + vz)) { z += vz; y += STEP; }
            else vz = 0;
            boolean hazard = geometry.touchesHazard(x, z, y, y + HEIGHT);
            if (hazard && !burning) return false;
            burning = hazard;
            var footing = geometry.footing(x, z, y, lowest);
            if (!burning) {
                if (footing.corners() < firm) return false;
                firm = footing.corners();
            }
            if (ground && footing.corners() > 0) y = Math.max(footing.floor(), y - STEP);  // up a step, or on over the edge of one
            double drag = grip ? CritForecast.GROUND_DRAG : CritForecast.AIR_DRAG;
            vx *= drag; vz *= drag;
            vy = (vy - CritForecast.GRAVITY) * CritForecast.FALL_DRAG;
            if (ground && !burning && y <= footing.floor() && Math.hypot(vx, vz) < STILL) return true;
        }
        return false;
    }

    private static boolean fits(RouteGeometry geometry, double x, double y, double z) {
        return !geometry.blocked(x, z, y, y + HEIGHT);
    }

    /** How far it rises before its head meets something, up to `most`. */
    private static double rise(RouteGeometry geometry, double x, double y, double z, double most) {
        double ceiling = most;
        while (ceiling > 0 && !fits(geometry, x, y + ceiling, z)) ceiling -= .05;
        return Math.max(0, ceiling);
    }
}
