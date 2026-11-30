package com.vulpine.mcb.body;

import com.vulpine.mcb.body.StrikeSlot.Kind;

import java.util.Arrays;
import java.util.Random;

/** The slot a block is struck with when no suitable tool is held: never a durable item while anything else is. */
public final class StrikeSlotTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    /** 36 slots, all durable, with the given overrides as (slot, kind) pairs. */
    private static Kind[] durable(Object... overrides) {
        var slots = new Kind[StrikeSlot.SLOTS];
        Arrays.fill(slots, Kind.DURABLE);
        for (int i = 0; i < overrides.length; i += 2) slots[(Integer) overrides[i]] = (Kind) overrides[i + 1];
        return slots;
    }

    public static void main(String[] args) {
        // A plain item or an empty hand selected: strike with it, no slot change.
        check(StrikeSlot.choose(durable(4, Kind.PLAIN), 4) == 4, "selected plain item stays");
        check(StrikeSlot.choose(durable(4, Kind.EMPTY, 1, Kind.EMPTY), 4) == 4, "selected empty slot stays");
        // A tool selected: the first empty or plain hotbar slot instead.
        check(StrikeSlot.choose(durable(6, Kind.EMPTY), 0) == 6, "selected durable: the empty hotbar slot");
        check(StrikeSlot.choose(durable(3, Kind.PLAIN, 7, Kind.EMPTY), 0) == 3,
                "selected durable: the first plain-or-empty hotbar slot");
        check(StrikeSlot.choose(durable(5, Kind.PLAIN), 2) == 5, "hotbar full, one plain item there: that slot");
        // Hotbar all durable: a main-inventory slot (9..35) is named, for the caller to swap up.
        check(StrikeSlot.choose(durable(20, Kind.PLAIN), 1) == 20, "plain item in the main inventory: swap it in");
        check(StrikeSlot.choose(durable(33, Kind.EMPTY), 1) == 33, "empty main slot: swap it in");
        check(StrikeSlot.choose(durable(12, Kind.EMPTY, 30, Kind.PLAIN), 1) == 12, "first such main slot");
        // Everything durable: the selected slot; the break still happens.
        check(StrikeSlot.choose(durable(), 7) == 7, "all 36 durable: the selected slot");

        // Never a durable item while an empty or plain slot exists anywhere; a hotbar slot when one is free.
        var random = new Random(20261130L);
        var kinds = Kind.values();
        for (int trial = 0; trial < 20000; trial++) {
            var slots = new Kind[StrikeSlot.SLOTS];
            double durableShare = random.nextDouble();
            for (int i = 0; i < slots.length; i++)
                slots[i] = random.nextDouble() < durableShare ? Kind.DURABLE : kinds[random.nextInt(kinds.length)];
            int selected = random.nextInt(9);
            int chosen = StrikeSlot.choose(slots, selected);
            boolean anyFree = Arrays.stream(slots).anyMatch(k -> k != Kind.DURABLE);
            boolean hotbarFree = Arrays.stream(slots, 0, 9).anyMatch(k -> k != Kind.DURABLE);
            check(chosen >= 0 && chosen < StrikeSlot.SLOTS, "slot in range, trial " + trial);
            if (anyFree) check(slots[chosen] != Kind.DURABLE, "never durable while a free slot exists, trial " + trial);
            else check(chosen == selected, "all durable: selected, trial " + trial);
            if (hotbarFree) check(chosen < 9, "a free hotbar slot is used before the main inventory, trial " + trial);
            if (slots[selected] != Kind.DURABLE) check(chosen == selected, "a free selected slot never changes, trial " + trial);
        }

        // Bad input is refused, not guessed at.
        for (int bad : new int[] {-1, 9}) {
            boolean refused = false;
            try { StrikeSlot.choose(durable(), bad); }
            catch (IllegalArgumentException expected) { refused = true; }
            check(refused, "selected slot " + bad + " refused");
        }
        boolean refused = false;
        try { StrikeSlot.choose(new Kind[9], 0); }
        catch (IllegalArgumentException expected) { refused = true; }
        check(refused, "a slot array that is not 36 long is refused");
        System.out.println("StrikeSlotTest ok");
    }
}
