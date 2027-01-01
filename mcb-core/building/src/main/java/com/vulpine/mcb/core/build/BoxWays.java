package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * The ways to the crew's boxes on a wide site: those on other floors are as far off as the stairs make them, and a body is led
 * there along the crew's map as it is to a stand ({@link WayLegs}).
 */
final class BoxWays implements SupplyLedger.Ways {
    /** A stand to use a box from is this near to it, on its floor. */
    private static final int BESIDE = 2;

    private final Crew crew;

    BoxWays(Crew crew) {
        this.crew = crew;
    }

    @Override
    public double far(Pose from, Cell box) {
        return Trips.way(from.cell(), box);
    }

    @Override
    public List<Cell> legs(Cell from, Cell box) {
        Cell stand = stand(box);
        List<Cell> way = stand == null ? null : crew.siteWalks.way(from, stand);
        return way == null || !WayLegs.round(from, stand, way) ? List.of() : WayLegs.cut(crew.reach(), way);
    }

    /** A walk leads to it, as far as the crew knows. One in a closed room has floor beside it and no way there. */
    boolean leads(Cell from, Cell box) {
        Cell stand = stand(box);
        return stand != null && crew.siteWalks.walk(from, stand) != Batch.NEVER;
    }

    private Cell stand(Cell box) {
        Cell stand = null;
        long nearest = Long.MAX_VALUE;
        for (int dx = -BESIDE; dx <= BESIDE; dx++) for (int dz = -BESIDE; dz <= BESIDE; dz++) for (int dy = -1; dy <= 1; dy++) {
            Cell c = box.offset(dx, dy, dz);
            long d = box.distanceSquared(c);
            if (d >= nearest || c.equals(box) || !crew.reach().world().standable(c)) continue;
            stand = c;
            nearest = d;
        }
        return stand;
    }
}
