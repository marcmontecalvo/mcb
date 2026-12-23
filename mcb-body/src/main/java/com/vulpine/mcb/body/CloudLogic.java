package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.List;

/** Damaging clouds lying on the ground (dragon's breath, a harming potion's) and when a body walks out of them. */
final class CloudLogic {
    record Cloud(double x, double y, double z, double radius) {}

    /** Start leaving a little before the edge: the game hurts by the body's centre, and a cloud grows. */
    static final double HALF_WIDTH = 0.3;
    /** Once leaving, go on until this far past the edge. */
    static final double CLEAR = 1.0;
    /** Clouds this near the body steer it too, so the way out of one is not the way into the next. */
    private static final double NEIGHBOUR = 3.0;
    private static final double BODY_HEIGHT = 1.8, CLOUD_HEIGHT = 0.5;
    /** A jump on the way out lifts the feet above the cloud for a moment; that is not being out of it. */
    private static final double HOP = 1.5;

    private CloudLogic() {}

    static boolean touches(double x, double y, double z, Cloud cloud, double margin) {
        return touches(x, y, z, cloud, margin, 0);
    }

    private static boolean touches(double x, double y, double z, Cloud cloud, double margin, double above) {
        double reach = cloud.radius() + HALF_WIDTH + margin;
        double dx = x - cloud.x(), dz = z - cloud.z();
        return dx * dx + dz * dz <= reach * reach
                && y < cloud.y() + CLOUD_HEIGHT + above && y + BODY_HEIGHT > cloud.y();
    }

    /** The clouds to get out of, or none when the body is not in one. */
    static List<Cloud> leaving(double x, double y, double z, List<Cloud> clouds, boolean alreadyLeaving) {
        double margin = alreadyLeaving ? CLEAR : 0, above = alreadyLeaving ? HOP : 0;
        if (clouds.stream().noneMatch(cloud -> touches(x, y, z, cloud, margin, above))) return List.of();
        List<Cloud> near = new ArrayList<>();
        for (Cloud cloud : clouds) if (touches(x, y, z, cloud, NEIGHBOUR, HOP)) near.add(cloud);
        return near;
    }

    /** How finely and how far a heading is followed to where it leaves the clouds. */
    private static final double MARCH = 0.5, MARCH_MAX = 24;
    /** A new heading must be this much shorter than the current one: no turning back and forth. */
    private static final double KEEP = 0.8;

    /**
     * The safe heading (EscapeLogic's eight) that is out of every one of these clouds soonest, {@code current} unless
     * another is clearly shorter; -1 when none is safe. Steering off the clouds' middles instead stands a body still
     * between two that overlap, where the pushes cancel.
     */
    static int wayOut(double x, double z, List<Cloud> clouds, boolean[] safe, int current) {
        int best = -1;
        double shortest = Double.POSITIVE_INFINITY;
        for (int h = 0; h < safe.length; h++) {
            if (!safe[h]) continue;
            double way = way(x, z, clouds, h) * (h == current ? KEEP : 1);
            if (way < shortest) { shortest = way; best = h; }
        }
        return best;
    }

    private static double way(double x, double z, List<Cloud> clouds, int heading) {
        double norm = Math.hypot(EscapeLogic.DX[heading], EscapeLogic.DZ[heading]);
        double dx = EscapeLogic.DX[heading] / norm, dz = EscapeLogic.DZ[heading] / norm;
        for (double along = 0; along < MARCH_MAX; along += MARCH) {
            double px = x + dx * along, pz = z + dz * along;
            if (clouds.stream().noneMatch(c -> Math.hypot(px - c.x(), pz - c.z()) <= c.radius() + HALF_WIDTH + CLEAR)) return along;
        }
        return MARCH_MAX;
    }
}
