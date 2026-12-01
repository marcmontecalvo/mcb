package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemFacts;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
    private final Map<String, ArrayDeque<Integer>> worn = new TreeMap<>();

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

    /** Adds as many as fit, each this worn (0 for new and for anything that does not wear). */
    int add(String item, int n, int wear) {
        int added = add(item, n);
        if (wear > 0) for (int i = 0; i < added; i++) worn.computeIfAbsent(item, key -> new ArrayDeque<>()).addLast(wear);
        return added;
    }

    /** One slot's worth of items. */
    record Stack(String item, int count, int wear) {}

    /** What lies in the slots, in item order, the pieces used first coming first. */
    List<Stack> stacks() {
        List<Stack> out = new ArrayList<>();
        counts.forEach((item, n) -> {
            var wear = new ArrayDeque<>(worn.getOrDefault(item, new ArrayDeque<>()));
            int size = SimItems.stackSize(item);
            for (int left = n; left > 0; left -= size) out.add(new Stack(item, Math.min(left, size), wear.isEmpty() ? 0 : wear.removeFirst()));
        });
        return out;
    }

    /** Takes out exactly {@code n} as stacks, the pieces used first coming first; empty when there are fewer. */
    List<Stack> take(String item, int n) {
        List<Stack> out = new ArrayList<>();
        if (n > count(item)) return out;
        int size = SimItems.stackSize(item);
        for (int left = n; left > 0; left -= size) {
            var wear = worn.get(item);
            int count = Math.min(left, size);
            out.add(new Stack(item, count, wear == null ? 0 : wear.getFirst()));
            remove(item, count);
        }
        return out;
    }

    /** Removes exactly {@code n}, or nothing and false when there are fewer. */
    public boolean remove(String item, int n) {
        if (n < 0) throw new IllegalArgumentException("negative count " + n);
        int have = count(item);
        if (have < n) return false;
        ArrayDeque<Integer> wear = worn.get(item);
        if (wear != null) {
            for (int i = 0; i < n && !wear.isEmpty(); i++) wear.removeFirst();
            if (wear.isEmpty()) worn.remove(item);
        }
        if (have == n) counts.remove(item);
        else counts.put(item, have - n);
        return true;
    }

    /** Remaining uses of the first copy used by a body, or zero for an absent or non-damageable item. */
    public int durabilityLeft(String item) {
        if (item == null || count(item) == 0) return 0;
        var wear = worn.get(item);
        return ItemFacts.vanilla().durability(item) - (wear == null ? 0 : wear.getFirst());
    }

    /** Wears the active copy once and removes it when its last use is spent. */
    public void wear(String item) {
        int left = durabilityLeft(item);
        if (left == 0) return;
        if (left == 1) {
            remove(item, 1);
        } else {
            var wear = worn.computeIfAbsent(item, key -> new ArrayDeque<>());
            if (!wear.isEmpty()) wear.removeFirst();
            wear.addFirst(ItemFacts.vanilla().durability(item) - left + 1);
        }
    }

    int transferTo(SimInventory target, String item, int requested) {
        int moved = target.add(item, Math.min(count(item), requested));
        ArrayDeque<Integer> damage = worn.get(item);
        if (damage != null && moved > 0) {
            var destination = target.worn.computeIfAbsent(item, key -> new ArrayDeque<>());
            int remaining = moved;
            for (int wear : damage) {
                if (remaining-- == 0) break;
                destination.addLast(wear);
            }
        }
        remove(item, moved);
        return moved;
    }

    /** Sorted item -> count, no zero entries. */
    public SortedMap<String, Integer> contents() {
        return Collections.unmodifiableSortedMap(new TreeMap<>(counts));
    }

    public Inventory snapshot() {
        Map<String, List<Integer>> uses = new TreeMap<>();
        for (Stack s : stacks()) {
            int durability = ItemFacts.vanilla().durability(s.item());
            if (durability > 0) uses.computeIfAbsent(s.item(), key -> new ArrayList<>()).add(durability - s.wear());
        }
        return new Inventory(counts, freeSlots(), uses);
    }

    private static int slotsFor(String item, int n) {
        int stack = SimItems.stackSize(item);
        return (n + stack - 1) / stack;
    }
}
