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

    /** The centres {x, z} to move away from, or none when the body is not in a cloud. */
    static List<double[]> leaving(double x, double y, double z, List<Cloud> clouds, boolean alreadyLeaving) {
        double margin = alreadyLeaving ? CLEAR : 0, above = alreadyLeaving ? HOP : 0;
        if (clouds.stream().noneMatch(cloud -> touches(x, y, z, cloud, margin, above))) return List.of();
        List<double[]> centres = new ArrayList<>();
        for (Cloud cloud : clouds)
            if (touches(x, y, z, cloud, NEIGHBOUR, HOP)) centres.add(new double[] {cloud.x(), cloud.z()});
        return centres;
    }
}
