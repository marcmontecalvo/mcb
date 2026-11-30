package com.vulpine.mcb.core.supply;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * One way to make an item: {@code id} is the recipe id the body's craft op takes, each
 * ingredient is a count of any one of its options, {@code station} says where it is made.
 */
public record Recipe(String id, List<Ingredient> inputs, String output, int count, Station station) {
    public enum Station {
        /** The 2x2 grid of the body's own inventory. */
        INVENTORY,
        CRAFTING_TABLE,
        /** Smelting; the body has no furnace action yet, so plans never use it (see API.md). */
        FURNACE;

        /** The item placed to make this station, or null for the inventory grid. */
        public String block() {
            return switch (this) {
                case INVENTORY -> null;
                case CRAFTING_TABLE -> Items.CRAFTING_TABLE;
                case FURNACE -> Items.FURNACE;
            };
        }
    }

    /** {@code count} of any one of {@code options} (options in order of preference). */
    public record Ingredient(List<String> options, int count) {
        public Ingredient {
            options = List.copyOf(options);
            if (options.isEmpty() || count <= 0) throw new IllegalArgumentException("ingredient needs options and a count");
        }

        public static Ingredient of(String item, int count) {
            return new Ingredient(List.of(item), count);
        }
    }

    public Recipe {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(station, "station");
        inputs = List.copyOf(inputs);
        if (inputs.isEmpty() || count <= 0) throw new IllegalArgumentException("recipe needs inputs and an output count");
    }

    /** Every item any ingredient may use. */
    public Set<String> inputItems() {
        Set<String> out = new TreeSet<>();
        for (Ingredient i : inputs) out.addAll(i.options());
        return out;
    }
}
