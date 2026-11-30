package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Inventory;
import java.util.Collections;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Items in slots with vanilla stack sizes: a body's inventory (36 slots) or a container's (27).
 * Items of one kind are packed into as few slots as their stack size allows; the simulator does
 * not model where in the grid a stack sits.
 */
public final class SimInventory {
    public static final int BODY_SLOTS = 36;
    public static final int CHEST_SLOTS = 27;

    private final int slots;
    private final TreeMap<String, Integer> counts = new TreeMap<>();

    public SimInventory(int slots) {
        if (slots <= 0) throw new IllegalArgumentException("slots must be positive: " + slots);
        this.slots = slots;
    }

    public static SimInventory of(int slots, Map<String, Integer> items) {
        SimInventory inv = new SimInventory(slots);
        items.forEach((item, n) -> {
            if (inv.add(item, n) != n) throw new IllegalArgumentException("does not fit in " + slots + " slots: " + items);
        });
        return inv;
    }

    public int slots() { return slots; }

    public int count(String item) { return counts.getOrDefault(item, 0); }

    public int usedSlots() {
        int used = 0;
        for (var e : counts.entrySet()) used += slotsFor(e.getKey(), e.getValue());
        return used;
    }

    public int freeSlots() { return slots - usedSlots(); }

    /** How many of {@code item} still fit. */
    public int room(String item) {
        int stack = SimItems.stackSize(item);
        int n = count(item);
        int partial = n % stack == 0 ? 0 : stack - n % stack;
        return partial + freeSlots() * stack;
    }

    /** Adds as many as fit and returns how many were added. */
    public int add(String item, int n) {
        if (n < 0) throw new IllegalArgumentException("negative count " + n);
        int added = Math.min(n, room(item));
        if (added > 0) counts.merge(item, added, Integer::sum);
        return added;
    }

    /** Removes exactly {@code n}, or nothing and false when there are fewer. */
    public boolean remove(String item, int n) {
        if (n < 0) throw new IllegalArgumentException("negative count " + n);
        int have = count(item);
        if (have < n) return false;
        if (have == n) counts.remove(item);
        else counts.put(item, have - n);
        return true;
    }

    /** Sorted item -> count, no zero entries. */
    public SortedMap<String, Integer> contents() {
        return Collections.unmodifiableSortedMap(new TreeMap<>(counts));
    }

    public Inventory snapshot() {
        return new Inventory(counts, freeSlots());
    }

    private static int slotsFor(String item, int n) {
        int stack = SimItems.stackSize(item);
        return (n + stack - 1) / stack;
    }
}
