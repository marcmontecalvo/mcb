package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.SlotItem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.IntStream;

/**
 * Slots with vanilla stack sizes: a body's inventory (36) or a container's (27). A stack stays in the slot it
 * landed in and nothing merges by itself, so a bag of partial stacks is as full as the game would say.
 *
 * <p>Where things land follows the game. An item the body picks up or is given goes to the partial stack of its
 * kind in the selected hotbar slot, else in the offhand, else the first partial stack from slot 0, else the first
 * empty slot (the hotbar is slots 0-8, the main rows 9-35; an empty selected slot has no priority). The offhand
 * lies outside the 36 slots: it is not counted, not listed and not taken from, as the live inventory snapshot
 * leaves it out. A tool wears in the selected slot when that holds it ({@link #select} is the live equip: the
 * lowest slot holding the item, swapped into the hotbar). What the menus
 * shift-click into the body (a withdrawal of a whole stack, a crafted stack, a furnace's output) goes the same way
 * but from the last hotbar slot back, then the main rows from their end. A part of a stack moved by hand goes
 * item by item in the menu's order: the main rows, then the hotbar. Anything taken out comes from the lowest
 * slot, a worn piece before a new one.
 *
 * <p>An item is named by its {@link ItemKey}: a request for a plain id is served by plain stacks first, then by any
 * stack of that id; a request for an exact item only by that item.
 */
public final class SimInventory {
    public static final int BODY_SLOTS = 36;
    public static final int CHEST_SLOTS = 27;
    private static final int HOTBAR = 9;

    /** What one slot holds; {@code wear} is the uses spent (0 for new and for anything that does not wear). */
    public record Stack(String item, int count, int wear) {
        Stack withCount(int n) { return new Stack(item, n, wear); }
    }

    private final Stack[] cells;
    /** The first slots are the hotbar: only a body's inventory has one. */
    private final int hotbar;
    /** The selected hotbar slot, the body's hand; 0 when there is no hotbar. */
    private int selected;
    /** The offhand: only a body's inventory has one; null when empty. */
    private Stack offhand;

    public SimInventory(int slots) {
        if (slots <= 0) throw new IllegalArgumentException("slots must be positive: " + slots);
        this.cells = new Stack[slots];
        this.hotbar = slots == BODY_SLOTS ? HOTBAR : 0;
    }

    public static SimInventory of(int slots, Map<String, Integer> items) {
        SimInventory inv = new SimInventory(slots);
        items.forEach((item, n) -> {
            if (inv.add(item, n) != n) throw new IllegalArgumentException("does not fit in " + slots + " slots: " + items);
        });
        return inv;
    }

    public SimInventory copy() {
        SimInventory out = new SimInventory(cells.length);
        System.arraycopy(cells, 0, out.cells, 0, cells.length);
        out.selected = selected;
        out.offhand = offhand;
        return out;
    }

    public int slots() { return cells.length; }

    /** The selected hotbar slot: the one in the body's hand. */
    public int selected() { return selected; }

    /** Selects a hotbar slot, as a number key does. */
    public void selectHotbar(int slot) {
        if (hotbar == 0) throw new IllegalArgumentException("no hotbar to select from");
        if (slot < 0 || slot >= hotbar) throw new IllegalArgumentException("not a hotbar slot: " + slot);
        selected = slot;
    }

    /**
     * Takes an item into the hand as the live equip does: the lowest slot holding it (worn or not), kept where it is
     * on the hotbar, else swapped into the first empty hotbar slot, else the selected one. Returns the selected slot,
     * or -1 (nothing changes) when none holds it, there is no hotbar, or {@code item} is null (the empty hand).
     */
    public int select(String item) {
        if (hotbar == 0 || item == null) return -1;
        int found = -1;
        for (int i = 0; i < cells.length && found < 0; i++) if (cells[i] != null && cells[i].item().equals(item)) found = i;
        for (int i = 0; i < cells.length && found < 0; i++) if (serves(cells[i], item)) found = i;
        if (found < 0) return -1;
        if (found >= hotbar) {
            int into = -1;
            for (int i = 0; i < hotbar && into < 0; i++) if (cells[i] == null) into = i;
            if (into < 0) into = selected;
            Stack swapped = cells[into];
            cells[into] = cells[found];
            cells[found] = swapped;
            found = into;
        }
        selected = found;
        return selected;
    }

    /** What lies in the offhand, or null when it is empty. */
    public Stack offhand() { return offhand; }

    /** Lays a stack in the empty offhand, as a scene's setup. */
    public void putOffhand(String item, int count) {
        if (hotbar == 0) throw new IllegalArgumentException("only a body has an offhand");
        if (offhand != null) throw new IllegalArgumentException("the offhand is taken");
        if (count < 1 || count > SimItems.stackSize(item)) throw new IllegalArgumentException(count + " " + item + " in one slot");
        offhand = new Stack(item, count, 0);
    }

    /** What lies in {@code slot}, or null when it is empty. */
    public Stack at(int slot) {
        if (slot < 0 || slot >= cells.length) throw new IllegalArgumentException("no slot " + slot + " of " + cells.length);
        return cells[slot];
    }

    /** Lays a stack in an empty slot, as a scene's setup: no merging, no moving. */
    public void put(int slot, String item, int count) { put(slot, item, count, 0); }

    public void put(int slot, String item, int count, int wear) {
        if (at(slot) != null) throw new IllegalArgumentException("slot " + slot + " is taken");
        if (count < 1 || count > SimItems.stackSize(item)) throw new IllegalArgumentException(count + " " + item + " in one slot");
        cells[slot] = new Stack(item, count, wear);
    }

    public int count(String item) {
        int n = 0;
        for (Stack s : cells) if (serves(s, item)) n += s.count();
        return n;
    }

    public int usedSlots() {
        int used = 0;
        for (Stack s : cells) if (s != null) used++;
        return used;
    }

    public int freeSlots() { return cells.length - usedSlots(); }

    /** How many of {@code item} still fit: the room in its partial stacks and in the empty slots. */
    public int room(String item) {
        int size = SimItems.stackSize(item);
        int room = 0;
        for (Stack s : cells) {
            if (s == null) room += size;
            else if (mergesWith(s, item, 0)) room += size - s.count();
        }
        return room;
    }

    /** Adds as many as fit and returns how many were added. */
    public int add(String item, int n) { return add(item, n, 0); }

    /** Adds as many as fit, each this worn (0 for new and for anything that does not wear). */
    int add(String item, int n, int wear) {
        if (n < 0) throw new IllegalArgumentException("negative count " + n);
        int size = SimItems.stackSize(item);
        int left = n;
        // the game looks first at the selected slot, then the offhand, for a stack with room
        if (hotbar > 0) {
            Stack hand = cells[selected];
            if (hand != null && mergesWith(hand, item, wear)) {
                int put = Math.min(left, size - hand.count());
                cells[selected] = hand.withCount(hand.count() + put);
                left -= put;
            }
            if (left > 0 && offhand != null && mergesWith(offhand, item, wear)) {
                int put = Math.min(left, size - offhand.count());
                offhand = offhand.withCount(offhand.count() + put);
                left -= put;
            }
        }
        return n - left + place(item, left, wear, forward());
    }

    /** Adds as many as fit as a menu's shift-click does, and returns how many were added. */
    public int addShifted(String item, int n) { return place(item, n, 0, shiftOrder()); }

    /** What lies in the slots, in slot order. */
    List<Stack> stacks() {
        List<Stack> out = new ArrayList<>();
        for (Stack s : cells) if (s != null) out.add(s);
        return out;
    }

    /** Takes out exactly {@code n}, a stack for each slot drawn from; empty when there are fewer. */
    List<Stack> take(String item, int n) {
        if (n < 0) throw new IllegalArgumentException("negative count " + n);
        List<Stack> out = new ArrayList<>();
        if (n > count(item)) return out;
        int left = n;
        for (int i : usedFirst(item)) {
            if (left == 0) break;
            Stack s = cells[i];
            int piece = Math.min(left, s.count());
            out.add(new Stack(s.item(), piece, s.wear()));
            cells[i] = piece == s.count() ? null : s.withCount(s.count() - piece);
            left -= piece;
        }
        return out;
    }

    /** Removes exactly {@code n}, or nothing and false when there are fewer. */
    public boolean remove(String item, int n) {
        if (n < 0) throw new IllegalArgumentException("negative count " + n);
        if (count(item) < n) return false;
        take(item, n);
        return true;
    }

    /** Remaining uses of the copy that wears (see {@link #wear}), or zero for an absent or non-damageable item. */
    public int durabilityLeft(String item) {
        if (item == null) return 0;
        int slot = activeSlot(item);
        return slot < 0 ? 0 : ItemFacts.vanilla().durability(item) - cells[slot].wear();
    }

    /**
     * Wears the active copy once and empties its slot when its last use is spent. The active copy is the one in
     * hand, as in the game; an item that is not in hand (a fixture ageing a tool nobody holds) wears its worn copy
     * first, then the lowest.
     */
    public void wear(String item) {
        int left = durabilityLeft(item);
        if (left == 0) return;
        int slot = activeSlot(item);
        Stack s = cells[slot];
        cells[slot] = left == 1 ? null : new Stack(s.item(), s.count(), s.wear() + 1);
    }

    private int activeSlot(String item) {
        if (hotbar > 0 && serves(cells[selected], item)) return selected;
        int[] used = usedFirst(item);
        return used.length == 0 ? -1 : used[0];
    }

    /**
     * Moves up to {@code requested} of {@code item} to {@code target} as the live body moves them through a menu:
     * the source's slots in the menu's order, a whole slot shift-clicked and a part of one item by item. What does
     * not fit stays. Returns how many moved.
     */
    int transferTo(SimInventory target, String item, int requested) {
        int left = Math.min(count(item), requested);
        int moved = 0;
        for (int i : plainFirst(menuOrder(), item)) {
            if (left == 0) break;
            Stack s = cells[i];
            int piece = Math.min(left, s.count());
            int arrived = target.place(s.item(), piece, s.wear(), piece == s.count() ? target.shiftOrder() : target.menuOrder());
            if (arrived > 0) cells[i] = arrived == s.count() ? null : s.withCount(s.count() - arrived);
            moved += arrived;
            left -= arrived;
            if (arrived < piece) break;
        }
        return moved;
    }

    /**
     * Brings one slot of {@code box} to what is asked, as a player does through its menu: what does not belong in it
     * comes out into these slots, and what it lacks goes in from them ({@code free}: from nowhere, as a creative
     * player's does). Returns null, or why not.
     */
    String bring(SlotItem asked, SimInventory box, boolean free) {
        Stack there = box.at(asked.slot());
        boolean belongs = there != null && serves(there, asked.key());
        int lacks = asked.count() - (belongs ? there.count() : 0);
        if (lacks <= 0) return null;
        if (!free && count(asked.key()) < lacks) return SimReasons.MISSING_ITEM;
        if (there != null && !belongs) {
            int out = free ? there.count() : place(there.item(), there.count(), there.wear(), shiftOrder());
            there = out == there.count() ? null : there.withCount(there.count() - out);
            box.cells[asked.slot()] = there;
            if (there != null) return SimReasons.INVENTORY_FULL;
        }
        String item = asked.key();
        if (!free) for (Stack s : take(asked.key(), lacks)) item = s.item();
        box.cells[asked.slot()] = there == null ? new Stack(item, lacks, 0) : there.withCount(asked.count());
        return null;
    }

    /** What each slot holds, by slot. */
    List<SlotItem> bySlot() {
        List<SlotItem> out = new ArrayList<>();
        for (int i = 0; i < cells.length; i++) if (cells[i] != null) out.add(new SlotItem(i, cells[i].item(), cells[i].count()));
        return out;
    }

    /** Sorted item key -> count, no zero entries. */
    public SortedMap<String, Integer> contents() {
        TreeMap<String, Integer> counts = new TreeMap<>();
        for (Stack s : cells) if (s != null) counts.merge(s.item(), s.count(), Integer::sum);
        return Collections.unmodifiableSortedMap(counts);
    }

    public Inventory snapshot() {
        Map<String, List<Integer>> uses = new TreeMap<>();
        for (Stack s : stacks()) {
            int durability = ItemFacts.vanilla().durability(s.item());
            if (durability > 0) uses.computeIfAbsent(ItemKey.id(s.item()), key -> new ArrayList<>()).add(durability - s.wear());
        }
        List<Inventory.Stack> slots = new ArrayList<>();
        for (int i = 0; i < cells.length; i++) if (cells[i] != null) slots.add(seen(i, cells[i]));
        Inventory.Stack arm = offhand == null ? null : seen(Inventory.OFFHAND_SLOT, offhand);
        return new Inventory(ItemKey.byId(contents()), freeSlots(), uses, slots, arm); // the sim holds no potions: no potion or effects
    }

    private static Inventory.Stack seen(int slot, Stack s) {
        int durability = ItemFacts.vanilla().durability(s.item());
        return new Inventory.Stack(slot, ItemKey.id(s.item()), s.count(), null, List.of(), Map.of(), ItemKey.data(s.item()),
            durability > 0 ? durability - s.wear() : 0);
    }

    private static boolean serves(Stack s, String item) {
        return s != null && ItemKey.serves(s.item(), item);
    }

    /** Of the slots in {@code order}, those that serve {@code item}, the ones that hold exactly it first. */
    private int[] plainFirst(int[] order, String item) {
        return IntStream.concat(
                IntStream.of(order).filter(i -> cells[i] != null && cells[i].item().equals(item)),
                IntStream.of(order).filter(i -> serves(cells[i], item) && !cells[i].item().equals(item)))
            .toArray();
    }

    /** Fills the partial stacks of the item in {@code order}, then the empty slots in it; returns how many fit. */
    private int place(String item, int n, int wear, int[] order) {
        if (n < 0) throw new IllegalArgumentException("negative count " + n);
        int size = SimItems.stackSize(item);
        int left = n;
        for (int i : order) {
            if (left == 0) break;
            Stack s = cells[i];
            if (s == null || !mergesWith(s, item, wear)) continue;
            int put = Math.min(left, size - s.count());
            cells[i] = s.withCount(s.count() + put);
            left -= put;
        }
        for (int i : order) {
            if (left == 0) break;
            if (cells[i] != null) continue;
            int put = Math.min(left, size);
            cells[i] = new Stack(item, put, wear);
            left -= put;
        }
        return n - left;
    }

    private static boolean mergesWith(Stack s, String item, int wear) {
        return s.item().equals(item) && s.wear() == wear && s.count() < SimItems.stackSize(item);
    }

    /** The slots holding {@code item}: a worn piece before a new one, each in slot order. */
    private int[] usedFirst(String item) {
        int[] held = plainFirst(forward(), item);
        return IntStream.concat(
                IntStream.of(held).filter(i -> cells[i].wear() > 0),
                IntStream.of(held).filter(i -> cells[i].wear() == 0))
            .toArray();
    }

    /** Slot order: what the game does for what a body picks up. */
    private int[] forward() { return IntStream.range(0, cells.length).toArray(); }

    /** A shift-click into a body: the hotbar from its end, then the main rows from theirs. */
    private int[] shiftOrder() {
        if (hotbar == 0) return forward();
        return IntStream.concat(IntStream.iterate(hotbar - 1, i -> i >= 0, i -> i - 1), IntStream.iterate(cells.length - 1, i -> i >= hotbar, i -> i - 1))
            .toArray();
    }

    /** A menu's order: the main rows, then the hotbar. */
    private int[] menuOrder() {
        if (hotbar == 0) return forward();
        return IntStream.concat(IntStream.range(hotbar, cells.length), IntStream.range(0, hotbar)).toArray();
    }
}
