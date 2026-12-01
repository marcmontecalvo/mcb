package com.vulpine.mcb.core.item;

import java.util.Objects;

/** One thing that may drop: {@code min} to {@code max} of an item, with a chance to drop at all. */
public record Loot(String item, int min, int max, double chance) {
    public Loot {
        Objects.requireNonNull(item, "item");
        if (min < 0 || max < min) throw new IllegalArgumentException("loot of " + item + " from " + min + " to " + max);
        if (!(chance > 0 && chance <= 1)) throw new IllegalArgumentException("loot of " + item + " with chance " + chance);
    }

    /** Exactly one, always. */
    public static Loot one(String item) {
        return new Loot(item, 1, 1, 1.0);
    }

    /** How many to expect from one block or animal. */
    public double expected() {
        return chance * (min + max) / 2;
    }

    /** Always the same number. */
    public boolean certain() {
        return chance >= 1 && min == max;
    }
}
