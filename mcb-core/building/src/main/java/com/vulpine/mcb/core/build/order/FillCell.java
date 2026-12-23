package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * A container that stands and lacks items.
 *
 * @param slots what goes in next, one load of it; empty when a body is only to look inside, or nothing of it can be had
 */
public record FillCell(Cell cell, List<SlotItem> slots, Zone zone, Status status) {
    /** Why it is not filled yet; {@link #READY} ones are tasks. */
    public enum Status {
        READY,
        /** Set aside by the job for now. */
        DEFERRED,
        /** The structure goes up first; what would run out of a hopper waits for all the rest, its redstone among it. */
        WAITS,
        /** The stock has nothing of what it still lacks. */
        SHORT
    }

    public FillCell {
        slots = List.copyOf(slots);
    }
}
