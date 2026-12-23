package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildTask.Writing;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;

/**
 * A container that stands and lacks items, or a sign that stands and lacks its words.
 *
 * @param slots what goes in next, one load of it; empty for a sign, when a body is only to look inside, or when nothing
 *              of it can be had
 * @param sign  what to write next; null for a container
 * @param cost  the items that go in, or the dye, ink and wax that go on
 */
public record FillCell(Cell cell, List<SlotItem> slots, Writing sign, Map<String, Integer> cost, Zone zone, Status status) {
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
        cost = Map.copyOf(cost);
    }
}
