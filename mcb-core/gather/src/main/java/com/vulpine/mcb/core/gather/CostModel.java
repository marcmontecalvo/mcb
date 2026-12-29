package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.gather.GatherSources.Animal;
import com.vulpine.mcb.core.gather.GatherSources.Block;
import com.vulpine.mcb.core.gather.ToolPolicy.Tool;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.item.Transform;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

final class CostModel {
    static final double EPS = 1e-9;
    static final double HELD = 0.1;
    /** One of what the crew's chests hold: dearer than what is held, for the walk to the chest. */
    static final double STORED = 0.2;
    static final double INF = Double.POSITIVE_INFINITY;
    static final int PLACE_TICKS = 20;
    static final int CRAFT_TICKS = 10;
    static final int TRANSFORM_TICKS = 60;
    private static final Set<String> BOUGHT_FUEL = Set.of("minecraft:coal", "minecraft:stick");
    private static final Set<String> HELD_FUEL = Set.of("minecraft:charcoal", "minecraft:coal_block", "minecraft:blaze_rod");
    private static final List<String> FUEL_TAGS = List.of("#minecraft:planks", "#minecraft:logs_that_burn");
    private static final Set<String> MOB_DROPS = Set.of("leather", "string", "feather", "bone", "gunpowder", "slime_ball",
        "ender_pearl", "blaze_rod", "spider_eye", "rotten_flesh", "ink_sac", "rabbit_hide", "phantom_membrane");

    sealed interface Source permits Mining, Mob, Conversion, Making {}
    record Mining(Block block) implements Source {}
    record Mob(Animal animal, Tool tool) implements Source {}
    record Conversion(Transform transform, Tool tool) implements Source {}
    record Making(Recipe recipe, Fuel fuel) implements Source {}
    record Fuel(String item, int ticks) {}
    record Quote(double cost, Source source) {}
    record Solution(Map<String, Double> cost, Map<String, Source> best) {}

    final GamePack pack;
    final Inventory inventory;
    final GatherPlanner.Options options;
    final HeldStock stock;
    final ToolPolicy toolPolicy;
    final GatherSources sources;
    final Map<String, List<Tool>> tools = new HashMap<>();
    private final Map<List<Object>, Replacements.Chain> chains = new HashMap<>();
    private final Map<List<Object>, Replacements.Chain> barredChains = new HashMap<>();
    private final Map<String, Double> beyond = new HashMap<>();
    final List<Fuel> fuels;
    final List<Fuel> expansionFuels;
    final String weapon;
    final double weaponFactor;
    final Solution held;
    final Solution fresh;

    CostModel(GamePack pack, Inventory inventory, GatherPlanner.Options options) {
        this(pack, inventory, options, HeldStock.FREE);
    }

    CostModel(GamePack pack, Inventory inventory, GatherPlanner.Options options, HeldStock stock) {
        this.pack = pack;
        this.inventory = inventory;
        this.options = options;
        this.stock = stock;
        this.sources = new GatherSources(pack, options.known());
        this.toolPolicy = new ToolPolicy(pack);
        for (String item : pack.itemIds()) {
            Tool tool = toolPolicy.tool(item);
            if (tool != null && ToolPolicy.KINDS.contains(tool.kind())) {
                tools.computeIfAbsent(tool.kind(), ignored -> new ArrayList<>()).add(tool);
            }
        }
        weapon = toolPolicy.huntingWeapon(inventory);
        Tool tool = weapon == null ? null : toolPolicy.tool(weapon);
        weaponFactor = tool == null ? 1.0 : Math.max(0.5, 1 - 0.1 * tool.rank());
        fuels = fuels();
        held = solve(true);
        fresh = solve(false);
        expansionFuels = expansionFuels();
    }

    private List<Fuel> fuels() {
        var allowed = new TreeSet<>(BOUGHT_FUEL);
        for (String tag : FUEL_TAGS) allowed.addAll(pack.tag(tag));
        for (String item : HELD_FUEL) if (inventory.has(item, 1) || stored(item) > 0) allowed.add(item);
        return allowed.stream().filter(i -> pack.items().durability(i) == 0)
            .map(i -> new Fuel(i, pack.items().fuelTicks(i))).filter(f -> f.ticks() > 0).toList();
    }

    private List<Fuel> expansionFuels() {
        var keep = new TreeSet<>(BOUGHT_FUEL);
        for (Fuel fuel : fuels) if (free(fuel.item()) > 0 || stored(fuel.item()) > 0) keep.add(fuel.item());
        for (String tag : FUEL_TAGS) {
            List<String> members = pack.tag(tag);
            fuels.stream().filter(fuel -> members.contains(fuel.item()))
                .min(Comparator.comparingDouble(fuel -> price(fresh.cost(), fuel.item())))
                .ifPresent(fuel -> keep.add(fuel.item()));
        }
        return fuels.stream().filter(fuel -> keep.contains(fuel.item())).toList();
    }

    /** How many of the held {@code item} no want keeps. */
    int free(String item) {
        return inventory.count(item) - stock.kept().getOrDefault(item, 0);
    }

    /** How many of {@code item} the crew's chests can spare. */
    int stored(String item) {
        return options.stored().getOrDefault(item, 0);
    }

    /** Whether a craft of {@code recipe} can take a whole slot, or more, from what is free. */
    boolean takesFree(Recipe recipe) {
        for (var input : recipe.inputs()) if (free(pick(input, held.cost())) > 0) return true;
        return false;
    }

    /**
     * The recipes of {@code item} that one craft's worth of free stock can start, cheapest first. Equipment is not
     * material: a tool or armour held is never smelted down because the arithmetic says it is cheap.
     */
    List<Making> fromStock(String item) {
        var found = new ArrayList<Quote>();
        for (Recipe recipe : sources.recipes.getOrDefault(item, List.of())) {
            boolean stocked = recipe.inputs().stream().anyMatch(input -> {
                String chosen = pick(input, held.cost());
                return free(chosen) >= input.count() && pack.items().durability(chosen) == 0;
            });
            if (!stocked) continue;
            Quote quote = quote(recipe, held.cost());
            if (quote != null) found.add(quote);
        }
        return found.stream().sorted(Comparator.comparingDouble(Quote::cost)).map(q -> (Making) q.source()).toList();
    }

    private Solution solve(boolean includeHeld) {
        Map<String, Double> cost = new HashMap<>();
        if (includeHeld) {
            options.stored().forEach((item, count) -> {
                if (count > 0) cost.put(item, STORED);
            });
            inventory.counts().keySet().stream().filter(item -> free(item) > 0).forEach(item -> cost.put(item, HELD));
        }
        // Relax only improving prices. Recompute the winning acquisition even for held items,
        // since their stack can cover only part of the demand.
        boolean changed;
        do {
            changed = false;
            for (String item : sources.producible) {
                double next = quote(item, cost).cost();
                if (next < price(cost, item) - EPS) {
                    cost.put(item, next);
                    changed = true;
                }
            }
        } while (changed);
        Map<String, Source> best = new LinkedHashMap<>();
        for (String item : sources.producible) {
            Source source = quote(item, cost).source();
            if (source != null) best.put(item, source);
        }
        return new Solution(cost, best);
    }

    private Quote quote(String item, Map<String, Double> cost) {
        double best = INF;
        Source source = null;
        for (Block block : sources.blocks.getOrDefault(item, List.of())) {
            for (Tool tool : miningTools(block, cost, null)) {
                double toolPrice = tool == null || inventory.has(tool.item(), 1) ? 0 : price(cost, tool.item()) / tool.durability();
                double candidate = (blockCost(block, tool) + toolPrice) / block.yield();
                if (candidate < best) {
                    best = candidate;
                    source = new Mining(block);
                }
            }
        }
        for (Animal animal : sources.animals.getOrDefault(item, List.of())) {
            Tool tool = animal.toolKind() == null ? null : cheapestTool(animal.toolKind(), cost);
            if (animal.toolKind() != null && tool == null) continue;
            double toolPrice = tool == null || inventory.has(tool.item(), 1) ? 0 : price(cost, tool.item()) / tool.durability();
            double candidate = (animalCost(animal) + toolPrice * discount(animal.known())) / animal.loot().expected();
            if (candidate < best) {
                best = candidate;
                source = new Mob(animal, tool);
            }
        }
        for (Transform transform : sources.transforms.getOrDefault(item, List.of())) {
            Tool tool = cheapestTool(transform.tool(), cost);
            if (tool == null) continue;
            double toolPrice = inventory.has(tool.item(), 1) ? 0 : price(cost, tool.item()) / tool.durability();
            double candidate = (price(cost, transform.input()) + TRANSFORM_TICKS + toolPrice) / transform.count();
            if (candidate < best) {
                best = candidate;
                source = new Conversion(transform, tool);
            }
        }
        for (Recipe recipe : sources.recipes.getOrDefault(item, List.of())) {
            Quote quote = quote(recipe, cost);
            if (quote != null && quote.cost() < best) {
                best = quote.cost();
                source = quote.source();
            }
        }
        return new Quote(best * options.prefer().getOrDefault(item, 1.0), source);
    }

    /** What one of its result costs by {@code recipe}, or null when it cannot be made. */
    private Quote quote(Recipe recipe, Map<String, Double> cost) {
        double total = 0;
        for (var input : recipe.inputs()) total += input.count() * price(cost, pick(input, cost));
        Fuel fuel = null;
        if (recipe.cookTicks() > 0) {
            double fuelCost = INF;
            for (Fuel option : fuels) {
                if (option.item().equals(recipe.output())) continue;
                double candidate = price(cost, option.item()) * units(8 * recipe.cookTicks(), option.ticks()) / 8;
                if (candidate < fuelCost) {
                    fuel = option;
                    fuelCost = candidate;
                }
            }
            total += fuelCost + recipe.cookTicks() * 0.25;
        }
        double station = hasStation(recipe.station()) ? 0 : price(cost, recipe.station().block()) + PLACE_TICKS;
        double candidate = (total + CRAFT_TICKS) / recipe.count() + station / 16.0;
        return Double.isFinite(candidate) ? new Quote(candidate, new Making(recipe, fuel)) : null;
    }

    List<Tool> miningTools(Block block, Map<String, Double> cost, Tool ceiling) {
        return miningTools(block, cost, ceiling, Set.of());
    }

    /** The same, making none of the {@code unmakeable} tools: those held still serve. */
    List<Tool> miningTools(Block block, Map<String, Double> cost, Tool ceiling, Set<String> unmakeable) {
        if (ceiling != null && unmakeable.contains(ceiling.item())) ceiling = null;
        List<Tool> choices = new ArrayList<>();
        if (!block.required() && block.rank() == 0) choices.add(null);
        Tool made = null;
        double cheapest = INF;
        for (Tool tool : block.kind() == null ? List.<Tool>of() : tools.getOrDefault(block.kind(), List.of())) {
            if (inventory.has(tool.item(), 1) && tool.rank() >= block.rank()) {
                choices.add(tool);
            } else if (ceiling == null && !unmakeable.contains(tool.item())
                && (block.required() || block.rank() > 0 && tool.rank() == block.rank())) {
                double candidate = price(cost, tool.item());
                if (made == null || candidate < cheapest) {
                    cheapest = candidate;
                    made = tool;
                }
            }
        }
        Tool extra = ceiling == null ? made : ceiling;
        if (extra != null && !choices.contains(extra)) choices.add(extra);
        return choices;
    }

    Replacements.Chain chain(Tool tool, Map<String, Integer> stock) {
        return chains.computeIfAbsent(List.of(tool.item(), stock), ignored -> Replacements.chain(this, tool, stock));
    }

    Replacements.Chain chainWithout(Tool tool, Map<String, Integer> stock) {
        return barredChains.computeIfAbsent(List.of(tool.item(), stock), ignored -> Replacements.chainWithout(this, tool, stock));
    }

    Tool ceiling(String kind, int rank) {
        return tools.getOrDefault(kind, List.of()).stream()
            .filter(tool -> tool.rank() == rank && Double.isFinite(price(held.cost(), tool.item())))
            .min(Comparator.comparingDouble(tool -> price(held.cost(), tool.item()))).orElse(null);
    }

    private Tool cheapestTool(String kind, Map<String, Double> cost) {
        Tool best = null;
        double lowest = INF;
        for (Tool tool : tools.getOrDefault(kind, List.of())) {
            double candidate = inventory.has(tool.item(), 1) ? HELD : price(cost, tool.item());
            if (candidate < lowest) {
                best = tool;
                lowest = candidate;
            }
        }
        return best;
    }

    double animalCost(Animal animal) {
        return ((animal.toolKind() == null ? 160 * weaponFactor : 80) + 200.0 / 8) * discount(animal.known());
    }

    static double blockCost(Block block, Tool tool) {
        double speed = tool == null ? 1 : tool.speed();
        return (40 + block.search() / 8 + Math.max(1, block.hardness() * 30 / speed)) * discount(block.known());
    }

    private static double discount(boolean known) {
        return known ? 0.8 : 1.0;
    }

    boolean hasStation(Recipe.Station station) {
        return station == Recipe.Station.INVENTORY || options.stations().contains(station);
    }

    static String stationName(Recipe.Station station) {
        return station.name().toLowerCase(Locale.ROOT);
    }

    /**
     * What one more of the item costs past its own free stock, the rest of the stock still counted: a held stack is
     * cheap only as far as it goes.
     */
    double beyondStock(String item) {
        if (free(item) <= 0) return price(held.cost(), item);
        return beyond.computeIfAbsent(item, ignored -> quote(item, held.cost()).cost());
    }

    /**
     * The option of the slot cheapest once its own held stack is used up: the one to take for more than that stack.
     * An option made out of another option of the slot is not one: it takes from the very stock that runs short.
     */
    String pickInBulk(Recipe.Ingredient ingredient) {
        String best = ingredient.options().getFirst();
        double lowest = beyondStock(best);
        for (String item : ingredient.options()) {
            if (madeFromAnother(item, ingredient)) continue;
            double candidate = beyondStock(item);
            if (candidate < lowest) {
                best = item;
                lowest = candidate;
            }
        }
        return best;
    }

    private boolean madeFromAnother(String item, Recipe.Ingredient ingredient) {
        return switch (held.best().get(item)) {
            case Making making -> making.recipe().inputs().stream()
                .anyMatch(input -> input.options().stream().anyMatch(o -> !o.equals(item) && ingredient.options().contains(o)));
            case Conversion conversion -> ingredient.options().contains(conversion.transform().input());
            case null, default -> false;
        };
    }

    static String pick(Recipe.Ingredient ingredient, Map<String, Double> cost) {
        String best = ingredient.options().getFirst();
        double lowest = price(cost, best);
        for (String item : ingredient.options()) {
            double candidate = price(cost, item);
            if (candidate < lowest) {
                best = item;
                lowest = candidate;
            }
        }
        return best;
    }

    static double price(Map<String, Double> cost, String item) {
        return cost.getOrDefault(item, INF);
    }

    static int units(double amount, double yield) {
        return (int) Math.ceil(amount / yield - EPS);
    }

    String reason(String item) {
        return reason(item, new java.util.HashSet<>());
    }

    private String reason(String item, Set<String> ancestors) {
        if (!pack.knows(item)) return "unknown item";
        if (!ancestors.add(item)) return "no source";
        List<String> reasons = new ArrayList<>();
        for (Block b : sources.blocks.getOrDefault(item, List.of())) reasons.add("needs tier " + pack.drops().tier(b.rank()));
        for (Recipe recipe : pack.recipes().producing(item)) {
            if (!GatherSources.STATIONS.contains(recipe.station())) reasons.add("needs station " + stationName(recipe.station()));
        }
        for (Recipe recipe : pack.recipes().producing(item)) {
            if (!GatherSources.STATIONS.contains(recipe.station())) continue;
            for (var input : recipe.inputs()) if (!Double.isFinite(price(held.cost(), pick(input, held.cost())))) {
                reasons.add(reason(input.options().getFirst(), ancestors));
            }
            if (!hasStation(recipe.station()) && !Double.isFinite(price(held.cost(), recipe.station().block()))) {
                reasons.add(reason(recipe.station().block(), ancestors));
            }
        }
        ancestors.remove(item);
        if (reasons.isEmpty() && (item.endsWith("_wool") || MOB_DROPS.contains(item.substring(item.indexOf(':') + 1)))) {
            return "needs mob drop";
        }
        return reasons.stream().min(Comparator.comparingInt(CostModel::reasonRank)).orElse("no source");
    }

    private static int reasonRank(String reason) {
        if (reason.startsWith("needs mob drop")) return 0;
        if (reason.startsWith("needs tier")) return 1;
        if (reason.startsWith("needs station")) return 3;
        return 4;
    }
}
