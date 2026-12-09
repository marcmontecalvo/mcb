package com.vulpine.mcb.core.world;

import java.util.List;

/** Items lying within radius of a point, in loaded chunks, sorted by uuid. */
public interface DropView {
    /** Vanilla item despawn timer in ticks (5 minutes). */
    int VANILLA_DESPAWN = 6000;
    /** Sentinel meaning server/world items never despawn on a timer. */
    int NEVER_DESPAWN = Integer.MAX_VALUE;

    List<Drop> near(double x, double y, double z, double radius);

    /** The same, around the middle of a cell's floor. */
    default List<Drop> near(Cell centre, double radius) {
        return near(centre.x() + 0.5, centre.y(), centre.z() + 0.5, radius);
    }

    /** World item despawn time in ticks, or {@link #NEVER_DESPAWN} when items never despawn. */
    default int despawnTicks() {
        return VANILLA_DESPAWN;
    }
}
