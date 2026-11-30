package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.supply.Recipe.Ingredient;
import com.vulpine.mcb.core.supply.Recipe.Station;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The recipes supply may craft with. Small on purpose: what builds make from their kit
 * (lantern, campfire and their chain, the crafting table, planks); the gather unit extends it
 * with {@link #add}. {@link #plan} is a plain depth-first expansion, not a gather planner.
 */
public final class RecipeBook {
    /** Expansion depth bound: the deepest vanilla chain here is lantern <- torch <- stick <- planks <- log. */
    static final int MAX_DEPTH = 8;

    private final Map<String, List<Recipe>> byOutput = new LinkedHashMap<>();

    public RecipeBook add(Recipe r) {
        byOutput.computeIfAbsent(r.output(), k -> new ArrayList<>()).add(r);
        return this;
    }

    /** Recipes making {@code item}, in the order added (first is preferred). */
    public List<Recipe> producing(String item) {
        return Collections.unmodifiableList(byOutput.getOrDefault(item, List.of()));
    }

    /**
     * How to make {@code want} from {@code have} (items on hand: carried plus reachable stock)
     * with recipes made at {@code usable} stations. What {@code have} already holds is taken
     * as is. A recipe runs batch by batch, so a short stock still yields as many as it can:
     * 24 lanterns wanted, iron for 10, plans 10 and lists 14 missing.
     */
    public CraftPlan plan(Map<String, Integer> want, Map<String, Integer> have, Set<Station> usable) {
        Expansion x = new Expansion(new LinkedHashMap<>(have), usable);
        Map<String, Integer> missing = new LinkedHashMap<>();
        want.forEach((item, n) -> {
            if (n <= 0) return;
            int left = x.takeStock(item, n);
            while (left > 0) {
                int made = x.craftOnce(item, 0, new LinkedHashSet<>());
                if (made == 0) break;
                int used = Math.min(made, left);
                x.surplus.merge(item, made - used, Integer::sum);
                left -= used;
            }
            if (left > 0) missing.merge(item, left, Integer::sum);
        });
        return new CraftPlan(x.mergedSteps(), x.inputs, x.stations(), missing);
    }

    /** Mutable state of one plan; {@link #copy} and {@link #restore} make a failed branch leave no trace. */
    private final class Expansion {
        Map<String, Integer> stock;
        Map<String, Integer> surplus = new LinkedHashMap<>();
        Map<String, Integer> inputs = new LinkedHashMap<>();
        List<CraftPlan.Step> steps = new ArrayList<>();
        final Set<Station> usable;

        Expansion(Map<String, Integer> stock, Set<Station> usable) {
            this.stock = stock;
            this.usable = usable;
        }

        /** Takes up to n from crafted leftovers, then from stock (recorded as an input); returns what is still needed. */
        int takeStock(String item, int n) {
            int fromSurplus = Math.min(n, surplus.getOrDefault(item, 0));
            if (fromSurplus > 0) surplus.merge(item, -fromSurplus, Integer::sum);
            n -= fromSurplus;
            int fromStock = Math.min(n, stock.getOrDefault(item, 0));
            if (fromStock > 0) {
                stock.merge(item, -fromStock, Integer::sum);
                inputs.merge(item, fromStock, Integer::sum);
            }
            return n - fromStock;
        }

        /** One batch of the first recipe for {@code item} that works; returns the count made, 0 if none can. */
        int craftOnce(String item, int depth, Set<String> path) {
            if (depth >= MAX_DEPTH || !path.add(item)) return 0;
            try {
                for (Recipe r : producing(item)) {
                    if (!usable.contains(r.station())) continue;
                    Expansion saved = copy();
                    Map<String, Integer> uses = new LinkedHashMap<>();
                    if (feed(r, depth, path, uses)) {
                        steps.add(new CraftPlan.Step(r, 1, uses));
                        return r.count();
                    }
                    restore(saved);
                }
                return 0;
            } finally {
                path.remove(item);
            }
        }

        /** Every ingredient of one batch: stock across the options first, then crafted, option by option. */
        private boolean feed(Recipe r, int depth, Set<String> path, Map<String, Integer> uses) {
            for (Ingredient ing : r.inputs()) {
                int left = ing.count();
                for (String option : ing.options()) {
                    int got = left - takeStock(option, left);
                    if (got > 0) uses.merge(option, got, Integer::sum);
                    left -= got;
                    if (left == 0) break;
                }
                for (String option : ing.options()) {
                    while (left > 0) {
                        int made = craftOnce(option, depth + 1, path);
                        if (made == 0) break;
                        int used = Math.min(made, left);
                        surplus.merge(option, made - used, Integer::sum);
                        uses.merge(option, used, Integer::sum);
                        left -= used;
                    }
                    if (left == 0) break;
                }
                if (left > 0) return false;
            }
            return true;
        }

        Expansion copy() {
            Expansion e = new Expansion(new LinkedHashMap<>(stock), usable);
            e.surplus = new LinkedHashMap<>(surplus);
            e.inputs = new LinkedHashMap<>(inputs);
            e.steps = new ArrayList<>(steps);
            return e;
        }

        void restore(Expansion e) {
            stock = e.stock;
            surplus = e.surplus;
            inputs = e.inputs;
            steps = e.steps;
        }

        /**
         * Batches of one recipe merged at its first batch: a recipe's first batch always follows
         * the first batch of each recipe feeding it, so the merged order still runs inputs first.
         */
        List<CraftPlan.Step> mergedSteps() {
            Map<String, CraftPlan.Step> merged = new LinkedHashMap<>();
            for (CraftPlan.Step s : steps) {
                merged.merge(s.recipe().id(), s, (a, b) -> {
                    Map<String, Integer> uses = new LinkedHashMap<>(a.uses());
                    b.uses().forEach((i, n) -> uses.merge(i, n, Integer::sum));
                    return new CraftPlan.Step(a.recipe(), a.times() + b.times(), uses);
                });
            }
            return List.copyOf(merged.values());
        }

        Set<Station> stations() {
            Set<Station> out = new LinkedHashSet<>();
            for (CraftPlan.Step s : steps) out.add(s.recipe().station());
            return out;
        }
    }

    private static final List<String> WOODS = List.of("oak", "birch", "spruce", "jungle", "acacia", "dark_oak");

    /**
     * What builds craft from their kit today (gather_runner Craft tasks in --supply runs):
     * lanterns and campfires from coal, with torches, sticks, planks and a crafting table.
     * Plain logs come before stripped ones in every option list: houses place stripped logs.
     */
    public static RecipeBook vanilla() {
        RecipeBook b = new RecipeBook();
        List<String> planks = new ArrayList<>(), logs = new ArrayList<>(), stripped = new ArrayList<>();
        for (String w : WOODS) {
            planks.add("minecraft:" + w + "_planks");
            logs.add("minecraft:" + w + "_log");
            stripped.add("minecraft:stripped_" + w + "_log");
        }
        List<String> anyLog = new ArrayList<>(logs);
        anyLog.addAll(stripped);
        List<String> coals = List.of("minecraft:coal", "minecraft:charcoal");
        b.add(new Recipe("minecraft:lantern",
            List.of(Ingredient.of("minecraft:iron_nugget", 8), Ingredient.of("minecraft:torch", 1)),
            "minecraft:lantern", 1, Station.CRAFTING_TABLE));
        b.add(new Recipe("minecraft:campfire",
            List.of(Ingredient.of("minecraft:stick", 3), new Ingredient(coals, 1), new Ingredient(anyLog, 3)),
            "minecraft:campfire", 1, Station.CRAFTING_TABLE));
        b.add(new Recipe("minecraft:torch",
            List.of(new Ingredient(coals, 1), Ingredient.of("minecraft:stick", 1)),
            "minecraft:torch", 4, Station.INVENTORY));
        b.add(new Recipe("minecraft:stick", List.of(new Ingredient(planks, 2)), "minecraft:stick", 4, Station.INVENTORY));
        b.add(new Recipe("minecraft:crafting_table", List.of(new Ingredient(planks, 4)),
            Items.CRAFTING_TABLE, 1, Station.INVENTORY));
        b.add(new Recipe("minecraft:iron_nugget", List.of(Ingredient.of("minecraft:iron_ingot", 1)),
            "minecraft:iron_nugget", 9, Station.INVENTORY));
        b.add(new Recipe("minecraft:coal", List.of(Ingredient.of("minecraft:coal_block", 1)),
            "minecraft:coal", 9, Station.INVENTORY));
        for (String w : WOODS) {
            String log = "minecraft:" + w + "_log";
            b.add(new Recipe("minecraft:" + w + "_planks",
                List.of(new Ingredient(List.of(log, "minecraft:stripped_" + w + "_log"), 1)),
                "minecraft:" + w + "_planks", 4, Station.INVENTORY));
        }
        // Modelled for the gather unit; never planned while the body has no furnace action.
        b.add(new Recipe("minecraft:iron_ingot_from_smelting_raw_iron", List.of(Ingredient.of("minecraft:raw_iron", 1)),
            "minecraft:iron_ingot", 1, Station.FURNACE));
        b.add(new Recipe("minecraft:coal_from_smelting_coal_ore", List.of(Ingredient.of("minecraft:coal_ore", 1)),
            "minecraft:coal", 1, Station.FURNACE));
        return b;
    }
}
