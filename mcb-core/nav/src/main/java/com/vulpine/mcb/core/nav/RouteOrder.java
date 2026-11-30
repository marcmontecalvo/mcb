package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;

/**
 * Follow these points with RouteMotor (2..32 points, each edge Chebyshev 1 horizontally, or a
 * vertical climb / swim rise). centerOnly: points are [p, p] and the motor only centres the body
 * within arrivalRadius (0..0.2). The motor opens doors on the way except those in keepShut.
 */
public record RouteOrder(String id, List<Spot> points, MovePolicy policy, boolean centerOnly,
                         double arrivalRadius, Set<Cell> keepShut) {
    public static final int MAX_POINTS = 32;

    public RouteOrder {
        points = List.copyOf(points);
        keepShut = Set.copyOf(keepShut);
        if (points.size() < 2 || points.size() > MAX_POINTS) throw new IllegalArgumentException("route needs 2..32 points: " + points.size());
    }
}
