package com.vulpine.mcb.core.world;

import java.util.List;

/** Items lying within radius of a point, in loaded chunks, sorted by uuid. */
public interface DropView {
    List<Drop> near(double x, double y, double z, double radius);

    /** The same, around the middle of a cell's floor. */
    default List<Drop> near(Cell centre, double radius) {
        return near(centre.x() + 0.5, centre.y(), centre.z() + 0.5, radius);
    }
}
