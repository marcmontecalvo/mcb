package com.vulpine.mcb.core.body;

import java.util.Objects;

/**
 * What a furnace holds.
 *
 * @param lit fuel is burning now
 * @param progress how far the item in the input slot is smelted, 0 to 1
 */
public record FurnaceState(Slot input, Slot fuel, Slot output, boolean lit, double progress) {
    /** One slot's stack; an empty slot has no item. */
    public record Slot(String item, int count) {
        public static final Slot EMPTY = new Slot(null, 0);

        public Slot {
            if (item == null ? count != 0 : count < 1) throw new IllegalArgumentException(count + " of " + item);
        }

        public static Slot of(String item, int count) {
            return new Slot(Objects.requireNonNull(item, "item"), count);
        }

        public boolean empty() {
            return item == null;
        }
    }

    public FurnaceState {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(fuel, "fuel");
        Objects.requireNonNull(output, "output");
        if (!(progress >= 0 && progress <= 1)) throw new IllegalArgumentException("progress out of 0..1: " + progress);
    }
}
