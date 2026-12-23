package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.FurnaceState;
import com.vulpine.mcb.core.body.FurnaceState.Slot;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.RecipeTable;
import com.vulpine.mcb.core.world.BlockState;

/**
 * A furnace, smoker or blast furnace: three slots, the fuel burning now and how far the item in the input slot
 * is cooked. Recipes, cooking times and fuel values are the game's own.
 */
public final class SimFurnace {
    /** A cold furnace forgets its progress at this rate. */
    private static final int COOLING = 2;
    private static final String LAVA_BUCKET = "minecraft:lava_bucket", BUCKET = "minecraft:bucket";

    private final Recipe.Station station;
    private Slot input = Slot.EMPTY, fuel = Slot.EMPTY, output = Slot.EMPTY;
    private int burning, cooked;

    private SimFurnace(Recipe.Station station) {
        this.station = station;
    }

    /** The furnace a block of this state is, or null. */
    static SimFurnace of(String state) {
        return switch (BlockState.name(state)) {
            case "minecraft:furnace" -> new SimFurnace(Recipe.Station.FURNACE);
            case "minecraft:blast_furnace" -> new SimFurnace(Recipe.Station.BLAST_FURNACE);
            case "minecraft:smoker" -> new SimFurnace(Recipe.Station.SMOKER);
            default -> null;
        };
    }

    public FurnaceState state() {
        Recipe r = recipe();
        return new FurnaceState(input, fuel, output, lit(), r == null ? 0 : (double) cooked / ticksFor(r));
    }

    public boolean lit() {
        return burning > 0;
    }

    boolean smelts(String item) {
        return RecipeTable.vanilla().smelting(station, item) != null;
    }

    boolean burns(String item) {
        return ItemFacts.vanilla().fuelTicks(item) > 0;
    }

    /** Puts up to {@code n} in the input slot and says how many went; -1 when it holds another item. */
    int load(String item, int n) {
        int moved = room(input, item, n);
        if (moved > 0) input = more(input, item, moved);
        return moved;
    }

    /** As {@link #load}, for the fuel slot. */
    int fuel(String item, int n) {
        int moved = room(fuel, item, n);
        if (moved > 0) fuel = more(fuel, item, moved);
        return moved;
    }

    /** Takes up to {@code n} out of the output slot. */
    void take(int n) {
        output = less(output, n);
    }

    /** Its three slots as the menu numbers them: input, fuel, output. */
    SimInventory box() {
        SimInventory out = new SimInventory(3);
        Slot[] slots = {input, fuel, output};
        for (int i = 0; i < slots.length; i++) if (!slots[i].empty()) out.put(i, slots[i].item(), slots[i].count());
        return out;
    }

    /** What a hand left in the input and fuel slots of {@link #box}. */
    void hold(SimInventory box) {
        input = slot(box.at(0));
        fuel = slot(box.at(1));
    }

    private static Slot slot(SimInventory.Stack s) {
        return s == null ? Slot.EMPTY : Slot.of(s.item(), s.count());
    }

    /** One tick: burn, light the next piece of fuel when there is something to cook, cook. */
    void tick() {
        if (burning > 0) burning--;
        Recipe r = recipe();
        boolean cooks = r != null && (output.empty() || output.item().equals(r.output()))
            && output.count() + r.count() <= ItemFacts.vanilla().stackSize(r.output());
        if (burning == 0 && cooks && !fuel.empty()) light();
        if (!cooks) {
            cooked = 0;
        } else if (burning == 0) {
            cooked = Math.max(0, cooked - COOLING);
        } else if (++cooked >= ticksFor(r)) {
            cooked = 0;
            input = less(input, 1);
            output = more(output, r.output(), r.count());
        }
    }

    private void light() {
        burning = ItemFacts.vanilla().fuelTicks(fuel.item()) / station.cookSpeed();
        // The lava is gone, its bucket stays in the slot.
        fuel = fuel.item().equals(LAVA_BUCKET) ? Slot.of(BUCKET, 1) : less(fuel, 1);
    }

    private int ticksFor(Recipe r) {
        return Math.ceilDiv(r.cookTicks(), station.cookSpeed());
    }

    private Recipe recipe() {
        return input.empty() ? null : RecipeTable.vanilla().smelting(station, input.item());
    }

    private static int room(Slot slot, String item, int n) {
        if (!slot.empty() && !slot.item().equals(item)) return -1;
        return Math.min(n, ItemFacts.vanilla().stackSize(item) - slot.count());
    }

    private static Slot more(Slot slot, String item, int n) {
        return Slot.of(item, slot.count() + n);
    }

    private static Slot less(Slot slot, int n) {
        return slot.count() > n ? Slot.of(slot.item(), slot.count() - n) : Slot.EMPTY;
    }
}
