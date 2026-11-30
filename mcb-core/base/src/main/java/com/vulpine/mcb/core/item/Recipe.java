package com.vulpine.mcb.core.item;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * One way to make an item: {@code id} is the recipe id the body's craft action takes, each
 * ingredient is a count of any one of its options, {@code station} says where it is made.
 *
 * @param cookTicks how long one takes to smelt at {@link Station#cookSpeed()} 1; 0 for a recipe that is not smelting
 */
public record Recipe(String id, List<Ingredient> inputs, String output, int count, Station station, int cookTicks) {
    public enum Station {
        /** The 2x2 grid of the body's own inventory. */
        INVENTORY,
        CRAFTING_TABLE,
        FURNACE,
        BLAST_FURNACE,
        SMOKER,
        CAMPFIRE,
        STONECUTTER,
        SMITHING_TABLE;

        /**
         * How many times faster than a furnace this smelts: a smoker and a blast furnace do a recipe in half its
         * cook ticks and burn a piece of fuel in half its fuel ticks (the game's {@code fast_cooking} blocks).
         */
        public int cookSpeed() {
            return this == BLAST_FURNACE || this == SMOKER ? 2 : 1;
        }

        /** The block that is this station, or null for the inventory grid. */
        public String block() {
            return this == INVENTORY ? null : "minecraft:" + name().toLowerCase(java.util.Locale.ROOT);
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
        if (cookTicks < 0) throw new IllegalArgumentException("cook ticks < 0: " + cookTicks);
    }

    public Recipe(String id, List<Ingredient> inputs, String output, int count, Station station) {
        this(id, inputs, output, count, station, 0);
    }

    /** Every item any ingredient may use. */
    public Set<String> inputItems() {
        Set<String> out = new TreeSet<>();
        for (Ingredient i : inputs) out.addAll(i.options());
        return out;
    }

    /**
     * What making this {@code times} times takes out of {@code have} (item to count), or null when that is short
     * of something. Each ingredient takes the option carried most (ties to the first) and mixes in the next
     * ones when that runs out, so the same inventory always crafts the same way. The ingredient with the
     * fewest options picks first: what only it can use is not spent on one that had a choice.
     */
    public Map<String, Integer> consume(Map<String, Integer> have, int times) {
        Map<String, Integer> left = new TreeMap<>(have);
        Map<String, Integer> take = new TreeMap<>();
        List<Ingredient> strictFirst = inputs.stream().sorted(Comparator.comparingInt(i -> i.options().size())).toList();
        for (Ingredient in : strictFirst) {
            int need = in.count() * times;
            List<String> mostFirst = in.options().stream()
                .sorted(Comparator.comparingInt((String o) -> -left.getOrDefault(o, 0)))
                .toList();
            for (String option : mostFirst) {
                int n = Math.min(need, left.getOrDefault(option, 0));
                if (n == 0) continue;
                left.merge(option, -n, Integer::sum);
                take.merge(option, n, Integer::sum);
                need -= n;
            }
            if (need > 0) return null;
        }
        return take;
    }
}
