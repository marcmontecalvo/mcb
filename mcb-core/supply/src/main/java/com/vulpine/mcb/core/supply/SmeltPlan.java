package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.Recipe.Station;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * What a build smelts next, as a player would: only what it is still short of once what its bodies carry, the chests
 * hold and the crew's furnaces are cooking are counted, and only what hands and a table cannot make. The rest is
 * planned with the furnace too, from what the job may spend (never what it still places), and the first smelting
 * step whose input is at hand now becomes the {@link Order}: a later stage waits for the one cooking before it.
 *
 * <p>The input is spread over up to {@link #MAX_FURNACES} furnaces, one per {@link #PER_FURNACE} items, as many as stand
 * free, sit in stock or can be made from spare cobblestone. Fuel goes coal block, coal, charcoal, blaze rod, then planks
 * and logs, sized from its burn ticks; a fuel that cannot cook all of it cooks what it can.
 */
public final class SmeltPlan {
    static final Set<Station> WITH_FURNACE = EnumSet.of(Station.INVENTORY, Station.CRAFTING_TABLE, Station.FURNACE);
    static final int MAX_FURNACES = 3;
    /** Items one more furnace is worth lighting for. */
    static final int PER_FURNACE = 8;
    static final String FURNACE = "minecraft:furnace";
    private static final String COBBLESTONE = "minecraft:cobblestone";
    private static final String STONE = "minecraft:stone";
    /** The fuels taken first, best first; planks and then logs come after them. */
    static final List<String> FUELS = List.of("minecraft:coal_block", "minecraft:coal", "minecraft:charcoal",
        "minecraft:blaze_rod");

    /** What one furnace gets: {@code count} to cook and {@code fuel} pieces to burn. */
    public record Load(int count, int fuel) {}

    /**
     * Cook {@code ingredient} by {@code recipe}, burning {@code fuel}, one {@link Load} per furnace; {@code place} of
     * those furnaces are to be placed first (from stock, or made from cobblestone).
     */
    public record Order(Recipe recipe, String ingredient, String fuel, List<Load> loads, int place) {
        public Order {
            loads = List.copyOf(loads);
            if (loads.isEmpty()) throw new IllegalArgumentException("an order loads at least one furnace");
        }

        public String result() { return recipe.output(); }

        public int count() { return loads.stream().mapToInt(Load::count).sum(); }

        public int fuelCount() { return loads.stream().mapToInt(Load::fuel).sum(); }
    }

    private SmeltPlan() {}

    /** The smelting {@code bodyId} should start now for {@code unbuilt} (item to count the build still places). */
    public static Optional<Order> plan(SupplyLedger ledger, String bodyId, Map<String, Integer> unbuilt, long tick) {
        Map<String, Integer> pending = ledger.furnaces().pendingOutput();
        Map<String, Integer> have = new TreeMap<>(ledger.stored());
        for (String b : ledger.bodies()) ledger.carried(b).counts().forEach((item, n) -> have.merge(item, n, Integer::sum));
        pending.forEach((item, n) -> have.merge(item, n, Integer::sum));
        Map<String, Integer> shortOf = new LinkedHashMap<>();
        unbuilt.forEach((item, n) -> {
            int left = n - have.getOrDefault(item, 0);
            if (left > 0) shortOf.put(item, left);
        });
        if (shortOf.isEmpty()) return Optional.empty();
        // The stock that covers what is unbuilt was counted above: the pool keeps it back, need or not.
        Map<String, Integer> beyondNeed = Crafting.spare(unbuilt, ledger.need());
        Map<String, Integer> now = Crafting.spare(Crafting.pool(ledger, bodyId, Set.of(), true, Map.of(), tick),
            beyondNeed);
        Map<String, Integer> rest = Crafting.missing(ledger, bodyId, shortOf, now, tick);
        if (rest.isEmpty()) return Optional.empty();
        // What cooks beyond the unbuilt counts as there: the stage after it is planned on it, nothing is smelted twice.
        Map<String, Integer> later = new TreeMap<>(now);
        Crafting.spare(pending, unbuilt).forEach((item, n) -> later.merge(item, n, Integer::sum));
        for (CraftPlan.Step step : ledger.recipes().plan(rest, later, WITH_FURNACE).steps()) {
            if (step.recipe().station() != Station.FURNACE) continue;
            Optional<Order> order = order(ledger, bodyId, step, now, tick);
            if (order.isPresent()) return order;
        }
        return Optional.empty();
    }

    /** The step as an order, from the part of its input at hand now; empty when none is, or no furnace or fuel. */
    private static Optional<Order> order(SupplyLedger ledger, String bodyId, CraftPlan.Step step,
                                         Map<String, Integer> now, long tick) {
        String ingredient = step.uses().keySet().stream().filter(i -> now.getOrDefault(i, 0) > 0)
            .max(Comparator.comparingInt(now::get)).orElse(null);
        if (ingredient == null) return Optional.empty();
        Recipe recipe = step.recipe();
        ItemFacts facts = ledger.facts();
        int count = Math.min(step.uses().get(ingredient), now.get(ingredient));
        int free = ledger.furnaces().free(tick).size();
        int furnaces = Math.min(MAX_FURNACES, free + toPlace(ledger, bodyId, without(now, ingredient, count), tick));
        if (furnaces == 0) return Optional.empty();
        int k = Math.min(furnaces, wanted(count));
        int perFurnace = Math.min(facts.stackSize(ingredient), facts.stackSize(recipe.output()) / recipe.count());
        count = Math.min(count, k * perFurnace);
        Fuel fuel = new Fuel(facts, recipe.cookTicks(), ingredient, now);
        List<String> fuels = fuels(facts, ingredient, now);
        for (String f : fuels) {
            List<Load> loads = fuel.loads(f, count, k);
            if (loads != null) return Optional.of(new Order(recipe, ingredient, f, loads, Math.max(0, k - free)));
        }
        // No fuel cooks all of it: the one that cooks the most, in as few furnaces as that needs.
        String best = null;
        int most = 0;
        for (String f : fuels) {
            int c = fuel.most(f, count);
            if (c > most) {
                most = c;
                best = f;
            }
        }
        if (best == null) return Optional.empty();
        for (int n = Math.min(k, wanted(most)); n >= 1; n--) {
            List<Load> loads = fuel.loads(best, most, n);
            if (loads != null) return Optional.of(new Order(recipe, ingredient, best, loads, Math.max(0, n - free)));
        }
        return Optional.empty();
    }

    /** How many furnaces {@code count} items are worth. */
    private static int wanted(int count) {
        return Math.min(MAX_FURNACES, Math.max(1, count / PER_FURNACE));
    }

    /** Furnaces the body could place: spare ones in stock, then ones made from spare cobblestone at a table. */
    private static int toPlace(SupplyLedger ledger, String bodyId, Map<String, Integer> pool, long tick) {
        int stocked = Math.min(MAX_FURNACES, pool.getOrDefault(FURNACE, 0));
        int more = MAX_FURNACES - stocked;
        if (more == 0) return stocked;
        Map<String, Integer> rest = new TreeMap<>(pool);
        rest.remove(FURNACE);
        return stocked + more - Crafting.missing(ledger, bodyId, Map.of(FURNACE, more), rest, tick).getOrDefault(FURNACE, 0);
    }

    private static Map<String, Integer> without(Map<String, Integer> pool, String item, int n) {
        Map<String, Integer> out = new TreeMap<>(pool);
        int left = out.getOrDefault(item, 0) - n;
        if (left > 0) out.put(item, left);
        else out.remove(item);
        return out;
    }

    /** The fuels at hand, best first: {@link #FUELS}, then planks, then logs. */
    private static List<String> fuels(ItemFacts facts, String ingredient, Map<String, Integer> pool) {
        List<String> out = new ArrayList<>();
        for (String f : FUELS) if (pool.containsKey(f)) out.add(f);
        for (String item : pool.keySet()) if (item.endsWith("_planks")) out.add(item);
        for (String item : pool.keySet()) if (item.endsWith("_log")) out.add(item);
        out.removeIf(f -> facts.fuelTicks(f) <= 0);
        return out;
    }

    /**
     * What of {@code stock} (stored plus carried, item to count) smelting for {@code unbuilt} still needs, so that a
     * site's pond fill never spends it: the cobblestone of the furnaces to be made (when something short needs a
     * furnace and fewer than {@link #MAX_FURNACES} stand or are spare), and the cobblestone or stone a short item is
     * smelted from. Empty when nothing short needs smelting.
     */
    public static Map<String, Integer> craftingReserve(SupplyLedger ledger, Map<String, Integer> unbuilt,
                                                       Map<String, Integer> stock) {
        Map<String, Integer> shortOf = new LinkedHashMap<>();
        unbuilt.forEach((item, n) -> {
            if (n > stock.getOrDefault(item, 0)) shortOf.put(item, n - stock.getOrDefault(item, 0));
        });
        if (shortOf.isEmpty()) return Map.of();
        RecipeBook recipes = ledger.recipes();
        Map<String, Integer> byHand = recipes.plan(shortOf, stock, EnumSet.of(Station.INVENTORY, Station.CRAFTING_TABLE))
            .missing();
        Map<String, Integer> reserve = new TreeMap<>();
        // Plan through furnaces from spare stock so indirect smelting chains (stone bricks, slabs) reserve cobble/stone.
        recipes.plan(byHand, Crafting.spare(stock, unbuilt), WITH_FURNACE).inputs().forEach((item, n) -> {
            if (COBBLESTONE.equals(item) || STONE.equals(item)) reserve.merge(item, n, Integer::sum);
        });
        boolean smelting = false;
        for (Map.Entry<String, Integer> e : byHand.entrySet()) {
            if (!smelts(recipes, e.getKey(), 0, new java.util.HashSet<>())) continue;
            smelting = true;
            for (Recipe r : recipes.producing(e.getKey())) {
                if (r.station() != Station.FURNACE) continue;
                for (Recipe.Ingredient in : r.inputs()) {
                    if (in.options().contains(COBBLESTONE)) reserve.merge(COBBLESTONE, e.getValue(), Math::max);
                    if (in.options().contains(STONE)) {
                        reserve.merge(STONE, e.getValue(), Math::max);
                        reserve.merge(COBBLESTONE, Math.max(0, e.getValue() - stock.getOrDefault(STONE, 0)), Math::max);
                    }
                }
                break;
            }
        }
        if (smelting) {
            int spareFurnaces = Math.max(0, stock.getOrDefault(FURNACE, 0) - unbuilt.getOrDefault(FURNACE, 0));
            int toMake = Math.max(0, MAX_FURNACES - ledger.furnaces().cells().size() - spareFurnaces);
            if (toMake > 0) reserve.merge(COBBLESTONE, 8 * toMake, Integer::sum);
        }
        reserve.values().removeIf(n -> n <= 0);
        return reserve;
    }

    /** True when some chain of recipes making {@code item} passes through a furnace (cycle-safe, depth-bounded). */
    private static boolean smelts(RecipeBook recipes, String item, int depth, Set<String> path) {
        if (depth >= RecipeBook.MAX_DEPTH || !path.add(item)) return false;
        try {
            for (Recipe r : recipes.producing(item)) {
                if (r.station() == Station.FURNACE) return true;
                for (Recipe.Ingredient in : r.inputs()) {
                    for (String option : in.options()) if (smelts(recipes, option, depth + 1, path)) return true;
                }
            }
            return false;
        } finally {
            path.remove(item);
        }
    }

    /**
     * True when {@code item} is one of {@code targets} or goes, through any chain of recipes, into making one of them
     * (raw iron into an ingot into a nugget into a lantern): what cooks for the targets' sake.
     */
    public static boolean feeds(RecipeBook recipes, String item, Collection<String> targets) {
        for (String target : targets) {
            if (feeds(recipes, item, target, 0, new java.util.HashSet<>())) return true;
        }
        return false;
    }

    private static boolean feeds(RecipeBook recipes, String item, String target, int depth, Set<String> seen) {
        if (item.equals(target)) return true;
        if (depth >= RecipeBook.MAX_DEPTH || !seen.add(target)) return false;
        try {
            for (Recipe r : recipes.producing(target)) {
                for (Recipe.Ingredient in : r.inputs()) {
                    for (String option : in.options()) if (feeds(recipes, item, option, depth + 1, seen)) return true;
                }
            }
            return false;
        } finally {
            seen.remove(target);
        }
    }

    /** Sizes the fuel of a split: each furnace burns its own, an ingredient burnt as fuel is not cooked as well. */
    private record Fuel(ItemFacts facts, int cookTicks, String ingredient, Map<String, Integer> pool) {
        /** {@code count} over {@code k} furnaces burning {@code fuel}, or null when the pool cannot fuel it. */
        List<Load> loads(String fuel, int count, int k) {
            int ticks = facts.fuelTicks(fuel);
            List<Load> out = new ArrayList<>();
            int pieces = 0;
            for (int i = 0; i < k; i++) {
                int n = count / k + (i < count % k ? 1 : 0);
                int burn = Math.ceilDiv(n * cookTicks, ticks);
                pieces += burn;
                out.add(new Load(n, burn));
            }
            int spent = pieces + (fuel.equals(ingredient) ? count : 0);
            return spent <= pool.getOrDefault(fuel, 0) ? out : null;
        }

        /** The most of {@code count} one furnace burning {@code fuel} can cook; 0 when none. */
        int most(String fuel, int count) {
            for (int c = count; c > 0; c--) if (loads(fuel, c, 1) != null) return c;
            return 0;
        }
    }
}
