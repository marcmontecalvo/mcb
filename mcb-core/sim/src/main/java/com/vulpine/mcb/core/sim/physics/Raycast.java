package com.vulpine.mcb.core.sim.physics;

/** A point moving in a straight line through the world's solid shapes (a thrown item's flight). */
final class Raycast {
    private Raycast() { }

    /** Where a flight ends: {@code t} is the fraction of the step travelled, {@code axis} the face's axis (0 x, 1 y, 2 z). */
    record Hit(double t, int axis) { }

    /** The first solid shape the point meets moving from {@code from} by {@code by}, or null when the step is clear. */
    static Hit first(PlayerPhysics body, double[] from, double[] by) {
        Aabb span = new Aabb(Math.min(from[0], from[0] + by[0]), Math.min(from[1], from[1] + by[1]),
                Math.min(from[2], from[2] + by[2]), Math.max(from[0], from[0] + by[0]),
                Math.max(from[1], from[1] + by[1]), Math.max(from[2], from[2] + by[2]));
        double first = Double.POSITIVE_INFINITY;
        int axis = -1;
        for (Aabb solid : body.world().boxes(span, body.stance(false))) {
            double[] lo = {solid.minX(), solid.minY(), solid.minZ()}, hi = {solid.maxX(), solid.maxY(), solid.maxZ()};
            double enter = 0, leave = 1;
            int face = -1;
            for (int a = 0; a < 3; a++) {
                if (by[a] == 0) {
                    if (from[a] <= lo[a] || from[a] >= hi[a]) leave = -1;
                    continue;
                }
                double t0 = ((by[a] > 0 ? lo[a] : hi[a]) - from[a]) / by[a];
                double t1 = ((by[a] > 0 ? hi[a] : lo[a]) - from[a]) / by[a];
                if (t0 >= enter) {
                    enter = t0;
                    face = a;
                }
                leave = Math.min(leave, t1);
            }
            if (face >= 0 && enter <= leave && enter < first) {
                first = enter;
                axis = face;
            }
        }
        return axis < 0 ? null : new Hit(first, axis);
    }
}
