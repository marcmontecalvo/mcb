package com.vulpine.mcb.body;

import java.util.Map;

/**
 * The reach unit's door into route's package-private {@code RouteGeometry}: spots are judged
 * standable by the motor's own geometry, never by a second copy. Delete this class once route
 * makes RouteGeometry and its Reader public (requested in mcb-core/reach/API.md).
 */
public final class RouteStanding {
    private RouteStanding() {}

    /** Cell facts as RouteGeometry reads them ({@code block}, {@code fluid}, {@code collision_boxes}, {@code properties}); null = unknown. */
    @FunctionalInterface
    public interface Facts {
        Map<String, Object> cell(int x, int y, int z);
    }

    /** A geometry over the facts. It caches every cell it reads: use one per decision, never across ticks. */
    public static RouteMotor.Geometry geometry(Facts facts) {
        return new RouteGeometry(facts::cell);
    }
}
