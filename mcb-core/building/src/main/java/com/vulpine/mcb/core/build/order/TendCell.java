package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;

/**
 * A cell whose block stands and is not what the template wants until something is used on it: more candles, a light,
 * bone meal; or an open one where a fire or a portal is lit.
 *
 * @param seen what stands there now
 * @param item what to use next, a tool of the stock's in place of its kind; null when the stock has none
 * @param left about what it still uses up
 */
public record TendCell(Cell cell, String seen, String item, Map<String, Integer> left, Zone zone, Status status) {
    /** Why it is not tended yet; {@link #READY} ones are tasks. */
    public enum Status {
        READY,
        /** Set aside by the job for now. */
        DEFERRED,
        /** The structure goes up first; a fire or a portal is lit when nothing else can be done. */
        WAITS,
        /** The stock has none of what it takes. */
        SHORT,
        /** Part of a portal: it opens with the cell of it that is lit. */
        OPENS,
        /** No whole obsidian frame stands round the portal. */
        NO_FRAME,
        /** Nothing for the fire to burn on. */
        NO_SUPPORT,
        /** Bone meal has done nothing for it for long: no room or no light, or the wrong ground. */
        BARREN
    }

    public TendCell {
        left = Map.copyOf(left);
    }
}
