package com.vulpine.mcb.body;

import net.minecraft.server.level.ServerPlayer;

/**
 * The slot a block is struck with when no suitable tool is held. A block cut by hand must never wear a tool
 * (an iron pickaxe or a sword selected with a full hotbar used to dig dirt and leaves). An item without
 * durability (dirt, torches, food, ...) takes no wear and strikes at bare-hand speed, so it is as good as an
 * empty hand and is never switched away from.
 */
final class StrikeSlot {
    /** Inventory slots considered: hotbar 0..8, then the main inventory 9..35. */
    static final int SLOTS = 36;
    static final int HOTBAR = 9;

    /** A slot as the rule sees it: empty, an item without durability, or a damageable item. */
    enum Kind { EMPTY, PLAIN, DURABLE }

    private StrikeSlot() {}

    /**
     * The inventory slot to strike with, in this order: the selected hotbar slot when it is not durable (no
     * slot change); the first hotbar slot that is not durable; the first main-inventory slot (9..35) that is
     * not durable, which the caller swaps up into the hotbar; else, everything durable, the selected slot,
     * since the break must still happen.
     */
    static int choose(Kind[] slots, int selected) {
        if (slots == null || slots.length != SLOTS) throw new IllegalArgumentException("expected " + SLOTS + " slots");
        if (selected < 0 || selected >= HOTBAR) throw new IllegalArgumentException("selected slot " + selected);
        if (slots[selected] != Kind.DURABLE) return selected;
        for (int i = 0; i < SLOTS; i++) if (slots[i] != Kind.DURABLE) return i; // hotbar first
        return selected;
    }

    /**
     * The hotbar slot to strike with when no tool suits the block: {@link #choose} over the player's
     * inventory, a main-inventory pick swapped the same tick into the selected slot (so only the selected
     * tool moves to the main inventory). The caller selects the returned slot.
     */
    static int wearFreeSlot(ServerPlayer player) {
        var inventory = player.getInventory();
        var slots = new Kind[SLOTS];
        for (int i = 0; i < SLOTS; i++) slots[i] = kind(inventory.getItem(i));
        int selected = inventory.getSelectedSlot();
        int slot = choose(slots, selected);
        return slot < HOTBAR ? slot : BodyActions.toHotbar(player, slot, selected);
    }

    private static Kind kind(net.minecraft.world.item.ItemStack stack) {
        if (stack.isEmpty()) return Kind.EMPTY;
        return stack.isDamageableItem() ? Kind.DURABLE : Kind.PLAIN;
    }
}
