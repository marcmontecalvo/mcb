package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.reach.FreeSpot;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Where a new crafting station may go: a free cell near {@code center}, not the body's feet and
 * not in {@code taken}. The job binds it to reach's {@link FreeSpot} (the one free-spot search);
 * tests may pass a lambda.
 */
@FunctionalInterface
public interface StationSpots {
    Optional<Cell> near(Cell center, Cell bodyFeet, Set<Cell> taken);

    /** reach's search over a fresh {@link ReachWorld} per decision (it caches reads within one). */
    static StationSpots reach(Supplier<ReachWorld> world) {
        return (center, feet, taken) -> FreeSpot.near(world.get(), center, feet, taken);
    }
}
