package com.vulpine.mcb.core.world;

import java.util.List;

/**
 * Living entities and players within radius of a point, in loaded chunks, sorted by uuid. A view made
 * for one body leaves that body out; a job's view ({@code JobContext.entities}) holds everyone.
 */
public interface EntityView {
    List<Entity> near(double x, double y, double z, double radius);

    /** The same, around the middle of a cell's floor. */
    default List<Entity> near(Cell centre, double radius) {
        return near(centre.x() + 0.5, centre.y(), centre.z() + 0.5, radius);
    }
}
