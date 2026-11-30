package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * Python's {@code interaction_goal.interacts}, re-expressed over a {@link ReachWorld}: a ray from the
 * eye to the target's centre, sampled every 0.1 blocks, stopped by any cell with a collision box and
 * by an unknown cell. The golden test runs it over every recorded case to prove this reading of the
 * Python rule is exact, so the cases where Java's executor rule differs are explained by the rules
 * and not by a misread world.
 */
final class PythonInteracts {
    private PythonInteracts() {}

    /** Returned by {@link #blocker} when the target is beyond reach. */
    static final Cell TOO_FAR = new Cell(Integer.MIN_VALUE, 0, 0);

    static boolean interacts(ReachWorld world, Cell node, Cell target, double reach) {
        return blocker(world, node, target, reach) == null;
    }

    /** The cell that makes the rule answer false ({@link #TOO_FAR} past reach), or null when it answers true. */
    static Cell blocker(ReachWorld world, Cell node, Cell target, double reach) {
        Vec eye = new Vec(node.x() + 0.5, node.y() + 1.62, node.z() + 0.5);
        Cell eyeCell = eye.cell();
        Vec centre = Vec.centre(target);
        double distance = eye.distance(centre);
        if (distance > reach) return TOO_FAR;
        int steps = Math.max(1, (int) Math.ceil(distance / 0.1));
        for (int i = 0; i < steps; i++) {
            Cell point = new Vec(eye.x() + (centre.x() - eye.x()) * i / steps, eye.y() + (centre.y() - eye.y()) * i / steps,
                eye.z() + (centre.z() - eye.z()) * i / steps).cell();
            if (point.equals(target)) return null;
            String state = world.state(point);
            if (state == null) return point;
            List<Box3> boxes = world.collision(point);
            if (point.equals(eyeCell) && state.startsWith("minecraft:scaffolding") && !boxes.isEmpty()) {
                // the body's own cell holds scaffolding: only a box the segment actually meets stops it
                if (boxes.stream().anyMatch(b -> segmentHits(eye, centre, point, b))) return point;
                continue;
            }
            if (!boxes.isEmpty()) return point;
        }
        return null;
    }

    private static boolean segmentHits(Vec a, Vec b, Cell cell, Box3 box) {
        double tmin = 0, tmax = 1;
        for (int i = 0; i < 3; i++) {
            double lo = cellCoord(cell, i) + box.min(i), hi = cellCoord(cell, i) + box.max(i);
            double d = b.get(i) - a.get(i);
            if (Math.abs(d) < 1e-12) {
                if (a.get(i) < lo || a.get(i) > hi) return false;
            } else {
                double t1 = (lo - a.get(i)) / d, t2 = (hi - a.get(i)) / d;
                tmin = Math.max(tmin, Math.min(t1, t2));
                tmax = Math.min(tmax, Math.max(t1, t2));
                if (tmin > tmax) return false;
            }
        }
        return true;
    }

    private static int cellCoord(Cell c, int axis) {
        return axis == 0 ? c.x() : axis == 1 ? c.y() : c.z();
    }
}
