package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.rules.GateReason;
import com.vulpine.mcb.core.build.rules.ItemCount;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;

/**
 * One template cell still to place, with its single {@link #status()} and the raw facts the status was
 * worked out from (a worker-shaped caller, such as one bot's batch, combines them its own way).
 *
 * @param state          what the body places (doors closed, a pot without its plant, dirt under farmland)
 * @param target         the template state
 * @param cost           everything the cell uses up, in Python's Counter order
 * @param gate           why it cannot be placed now regardless of stock, or null
 * @param groundSupported the cell below is solid now (a sort key: supported cells first)
 * @param insideCorner   two template blocks beside it at right angles (a sort key: such cells first)
 * @param shortOfStock   the stock does not cover {@link #cost()}
 * @param glazingHeld    glass waiting for a ready detail near it
 * @param sealedBlocker  under or beside a foothold that would be sealed in
 * @param pendingBelow   a cell lower in its column is still to place (and is not a held-back detail)
 */
public record PlaceCell(Cell cell, String state, String target, Map<String, Integer> cost, ItemCount item, Zone zone,
                        GateReason gate, PlaceStatus status, boolean structure, boolean detail, boolean door,
                        boolean glazing, boolean fluid, boolean groundSupported, boolean insideCorner,
                        boolean shortOfStock, boolean deferred, boolean glazingHeld, boolean sealedBlocker,
                        boolean pendingBelow) {
    /** Every rule that does not depend on a worker's position passes. */
    public boolean open() {
        return status == PlaceStatus.READY || status == PlaceStatus.ABOVE_LAYER;
    }
}
