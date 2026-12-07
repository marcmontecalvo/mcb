package com.vulpine.mcb.core.combat;

/** A position in the world (blocks), as the fight rules measure it. */
public record Point(double x, double y, double z) {
    public double dist(Point o) {
        return Math.sqrt(sq(x - o.x) + sq(y - o.y) + sq(z - o.z));
    }

    /** Distance on the ground plane, ignoring height. */
    public double flat(Point o) {
        return Math.hypot(x - o.x, z - o.z);
    }

    private static double sq(double v) {
        return v * v;
    }
}
