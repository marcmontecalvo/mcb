package com.vulpine.mcb.core.nav;

import java.util.List;

/** A stretch of open water for TideMotor: the route's cells over it, and the level of the Riptide trident to ride. */
public record TideOrder(String id, List<Spot> points, int level) {
    public TideOrder {
        points = List.copyOf(points);
    }
}
