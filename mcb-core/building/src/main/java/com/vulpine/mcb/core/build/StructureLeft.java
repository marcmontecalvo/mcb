package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.PlaceStatus;
import com.vulpine.mcb.core.build.order.Plan;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Whether structure work is still left that the job can do, which is what holds the structure phase
 * ({@code structure_done} itself waits for every structure cell to be in).
 * A cell no stand reaches ({@code no_stance}) does not hold it, nor does what the rules give up with it.
 * Nor does a gated cell that waits only on such cells: a floating plank of the roof ridge has nothing to
 * be placed against until the unreachable eaves below it are in, so it waits for towers, not for this
 * job (house-large left 134 such cells holding the milestone with nothing to do, until the job read
 * "blocked"). A gated cell holds it when it touches structure work that can still happen, since that
 * work gives it its face or support. What is held back until the rest of a machine is in ({@code held}) waits for the
 * details, so it does not hold it either.
 */
final class StructureLeft {
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private StructureLeft() {}

    static boolean any(Plan plan, Deferrals deferrals, long tick, Set<Cell> held, Predicate<Cell> stuck) {
        if (plan.placeList().farStructure() > 0) return true;
        Map<Cell, PlaceCell> gated = new HashMap<>();
        for (PlaceCell c : plan.places()) {
            if (!c.structure() || held.contains(c.cell()) || plan.givenUp().contains(c.cell()) || deferrals.stanceless(c.cell(), tick) || stuck.test(c.cell())) continue;
            if (c.status() != PlaceStatus.GATED) return true;
            gated.put(c.cell(), c);
        }
        if (gated.isEmpty()) return false;
        // every structure cell open is gated: some may still be next to work outside the structure set
        // (a detail below, a break): a gated cell holds only when a doable cell touches it
        Set<Cell> doable = new HashSet<>();
        for (PlaceCell c : plan.places()) {
            if (gated.containsKey(c.cell()) || plan.givenUp().contains(c.cell()) || deferrals.stanceless(c.cell(), tick) || stuck.test(c.cell())) continue;
            if (c.status() == PlaceStatus.READY || c.status() == PlaceStatus.SHORT) doable.add(c.cell());
        }
        for (Cell g : gated.keySet()) {
            for (int[] f : FACES) {
                if (doable.contains(g.offset(f[0], f[1], f[2]))) return true;
            }
        }
        return false;
    }
}
