package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildTask.Writing;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;

/**
 * A container that stands and lacks items, a sign that stands and lacks its words, or a place for a frame, painting, stand or cart.
 *
 * @param slots what goes in next, one load of it; empty for a sign, when a body is only to look inside, or when nothing
 *              of it can be had
 * @param sign  what to write next; null for a container
 * @param fixture what is to be there after the next visit; null for a container or a sign, and when nothing of it can be had
 * @param cost  the items that go in, or the dye, ink and wax that go on
 */
public record FillCell(Cell cell, List<SlotItem> slots, Writing sign, Fixture fixture, Map<String, Integer> cost, Zone zone, Status status) {
    /** Why it is not filled yet; {@link #READY} ones are tasks. */
    public enum Status {
        READY,
        /** Set aside by the job for now. */
        DEFERRED,
        /** The structure goes up first, and what hangs or stands about after everything else; what would run out of a hopper waits for all the rest, its redstone among it. */
        WAITS,
        /** The stock has nothing of what it still lacks. */
        SHORT
    }

    /** A container or a sign. */
    public FillCell(Cell cell, List<SlotItem> slots, Writing sign, Map<String, Integer> cost, Zone zone, Status status) {
        this(cell, slots, sign, null, cost, zone, status);
    }

    public FillCell {
        slots = List.copyOf(slots);
        cost = Map.copyOf(cost);
    }
}
