package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;

/**
 * A cell that lacks its water or lava: an open cell, or a block to waterlog.
 *
 * @param item the full bucket it takes
 */
public record PourCell(Cell cell, String item, Zone zone, Status status) {
    /** Why a cell is not poured yet; {@link #READY} ones are tasks. */
    public enum Status {
        READY,
        /** Set aside by the job for now. */
        DEFERRED,
        /** The basin it belongs to still has a hole in its floor or walls. */
        WALLS,
        /** A lower layer of the basin is poured first. */
        LOWER,
        /** Two sources beside it make it one. */
        FILLS,
        /** The stock is short: the cells that make a source to refill from are poured first. */
        SOURCE_FIRST,
        /** The stock holds no full bucket. */
        NO_BUCKET
    }
}
