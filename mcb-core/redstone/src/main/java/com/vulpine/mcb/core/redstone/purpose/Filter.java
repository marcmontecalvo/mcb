package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A hopper that lets one kind of item through: its other slots are full of place holders, a comparator tells how full it is, and a hopper
 * below takes the item out once there is more of it than the lock lets by.
 *
 * @param item what it lets through; null when the drawing does not say, since nothing is in it
 * @param below the hopper that takes it out
 */
record Filter(Cell hopper, Cell below, String item) {
    /** The filter a comparator reads, or null when that is none. */
    static Filter read(Drawing drawing, Cell comparator) {
        Cell hopper = drawing.front(comparator), below = hopper.offset(0, -1, 0);
        if (!drawing.name(hopper).equals("hopper") || !drawing.name(below).equals("hopper")) return null;
        // it must not push on what it holds
        if (drawing.holds(drawing.front(hopper))) return null;
        List<SlotItem> slots = drawing.slots(hopper);
        if (slots.isEmpty()) return new Filter(hopper, below, null);
        Map<String, Integer> places = new HashMap<>();
        slots.forEach(s -> places.merge(s.key(), 1, Integer::sum));
        // the place holder is what is in most of the slots
        String holder = slots.stream().map(SlotItem::key).max(java.util.Comparator.comparing(places::get)).orElseThrow();
        if (slots.size() < 5 || places.get(holder) < 2 || places.size() < 2) return null;
        return new Filter(hopper, below, slots.stream().map(SlotItem::key).filter(key -> !key.equals(holder)).findFirst().orElseThrow());
    }
}
