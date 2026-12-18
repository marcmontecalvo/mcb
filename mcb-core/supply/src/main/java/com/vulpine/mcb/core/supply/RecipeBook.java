package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.Recipe.Ingredient;
import com.vulpine.mcb.core.item.Recipe.Station;
import com.vulpine.mcb.core.item.RecipeTable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

    /** What builds make from their kit, by the game's recipe id, in order of preference per output. */
    private static final List<String> KIT = List.of("minecraft:lantern", "minecraft:campfire", "minecraft:torch",
        "minecraft:stick", "minecraft:crafting_table", "minecraft:furnace", "minecraft:iron_nugget",
        "minecraft:coal", "minecraft:iron_ingot_from_smelting_raw_iron", "minecraft:coal_from_smelting_coal_ore",
        "minecraft:stone", "minecraft:smooth_stone", "minecraft:glass", "minecraft:brick",
        "minecraft:gold_ingot_from_smelting_raw_gold", "minecraft:copper_ingot_from_smelting_raw_copper",
        "minecraft:charcoal");

    /**
     * What builds craft from their kit today (gather_runner Craft tasks in --supply runs): lanterns and
     * campfires from coal, with torches, sticks, the planks of every wood, a crafting table and a furnace;
     * and, for a caller with a furnace, the smelting behind them and behind the blocks builds place (stone,
     * smooth stone, glass, bricks, gold and copper ingots, charcoal for fuel). Drawn from the shared
     * {@link RecipeTable}; only the order of an ingredient's options is this book's own.
     */
    public static RecipeBook vanilla() {
        RecipeTable game = RecipeTable.vanilla();
        RecipeBook b = new RecipeBook();
        for (String id : KIT) b.add(preferPlain(Objects.requireNonNull(game.get(id), id)));
        for (Recipe r : game.all()) {
            if (r.output().endsWith("_planks")) b.add(preferPlain(r));
        }
        return b;
    }

    /** Plain logs before stripped ones and bark in every option list: houses place those. */
    private static Recipe preferPlain(Recipe r) {
        List<Ingredient> inputs = r.inputs().stream()
            .map(in -> new Ingredient(in.options().stream()
                .sorted(Comparator.comparingInt(RecipeBook::worked)).toList(), in.count()))
            .toList();
        return new Recipe(r.id(), inputs, r.output(), r.count(), r.station(), r.cookTicks());
    }

    private static int worked(String item) {
        return item.contains("stripped_") ? 2 : item.endsWith("_wood") || item.endsWith("_hyphae") ? 1 : 0;
    }
}
