package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.gather.CostModel.Making;
import com.vulpine.mcb.core.gather.GatherPlanner.Missing;
import com.vulpine.mcb.core.gather.GatherSources.Block;
import com.vulpine.mcb.core.gather.ToolPolicy.Tool;
import com.vulpine.mcb.core.item.Recipe;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;

final class PlanExpansion {
    private final CostModel model;
    private final Replacements replacements;
    private final PlanGraph graph;
    private final Set<String> targets;
    private final Set<String> flexible;
    private final Map<String, Integer> need;
    private final Map<String, Integer> make;
    private final Map<String, Integer> have;
    private final Map<String, Set<String>> alternatives;
    private final Map<String, Integer> uses = new LinkedHashMap<>();
    private final Map<String, List<GatherStep>> steps = new LinkedHashMap<>();
    private final Map<String, Set<String>> dependencies = new LinkedHashMap<>();
    private final Set<Recipe.Station> stations = new HashSet<>();
    final Map<String, Integer> surplus = new LinkedHashMap<>();
    final List<Missing> missing = new ArrayList<>();
    double cost;

    /**
     * Expands until the tools it plans cover the uses its work takes, and returns that expansion.
     *
     * @param replacing how the worn tools are replaced, from the copies to make and what is mined before any is made
     */
    static PlanExpansion settle(CostModel model, Map<String, Integer> targets, Map<String, Set<String>> groups,
                                Set<String> flexible, Map<String, Integer> ceilings,
                                BiFunction<Map<String, Integer>, Map<String, Map<String, Integer>>, Replacements> replacing) {
        var tools = new LinkedHashMap<String, Integer>();
        Map<String, Map<String, Integer>> work = Map.of();
        // Re-price after adding tool crafts. A plan that consumes all its spare uses needs another pass.
        for (int pass = 0; ; pass++) {
            var expansion = new PlanExpansion(model, targets, groups, flexible, ceilings, tools, replacing.apply(tools, work));
            expansion.expand();
            // The first pass makes no tool, so what it mines is the work's own.
            if (pass == 0) work = expansion.work();
            var required = expansion.requiredTools();
            if (pass == 7 || required.entrySet().stream().allMatch(e -> e.getValue() <= tools.getOrDefault(e.getKey(), 0))) {
                return expansion;
            }
            required.forEach((item, count) -> tools.merge(item, count, Math::max));
        }
    }

    private PlanExpansion(CostModel model, Map<String, Integer> targets, Map<String, Set<String>> groups,
                          Set<String> flexible, Map<String, Integer> ceilings, Map<String, Integer> make,
                          Replacements replacements) {
        this.model = model;
        this.replacements = replacements;
        this.graph = new PlanGraph(model, ceilings, replacements);
        this.targets = Set.copyOf(targets.keySet());
        this.flexible = flexible;
        this.need = new LinkedHashMap<>(targets);
        this.make = make;
        this.have = new HashMap<>(model.inventory.counts());
        this.alternatives = new HashMap<>(groups);
        // A required tool count is NEW copies: the copies held are already counted in their uses left, and
        // must not also be taken against it, whichever way the tool's cycle with its own material is cut.
        // A tool also asked for (a spare of the kit) needs them on top of the copies held, which count toward
        // what was asked but not toward the work.
        make.forEach((item, count) -> {
            if (this.targets.contains(item)) {
                need.merge(item, model.inventory.count(item) + count, Math::max);
            } else {
                need.put(item, count);
                have.put(item, 0);
            }
        });
    }

    private void expand() {
        for (String item : graph.consumersFirst(need.keySet())) {
            int count = need.getOrDefault(item, 0);
            int taken = Math.min(have.getOrDefault(item, 0), count);
            have.merge(item, -taken, Integer::sum);
            int left = count - taken;
            if (left == 0) continue;
            var source = graph.selected.get(item);
            if (source == null) {
                missing.add(new Missing(item, model.reason(item)));
                continue;
            }
            var deps = dependencies.computeIfAbsent(item, ignored -> new HashSet<>());
            var stocked = stockConversion(item, left);
            switch (stocked == null ? source : stocked) {
                case CostModel.Mining mining -> mine(item, left, taken, mining.block(), deps);
                case CostModel.Mob mob -> animal(item, left, mob, deps);
                case CostModel.Conversion conversion -> transform(item, left, conversion, deps);
                case Making making -> make(item, left, making, deps);
            }
        }
    }

    private Making stockConversion(String item, int n) {
        if (!(model.held.best().get(item) instanceof Making original) || original.fuel() != null
            || original.equals(graph.selected.get(item))) return null;
        var recipe = original.recipe();
        if (!model.hasStation(recipe.station()) && !stations.contains(recipe.station())) return null;
        int times = Math.ceilDiv(n, recipe.count());
        for (var input : recipe.inputs()) {
            String chosen = CostModel.pick(input, model.held.cost());
            if (have.getOrDefault(chosen, 0) < input.count() * times) return null;
        }
        return original;
    }

    List<GatherStep.Gather> mining() {
        return steps.values().stream().flatMap(List::stream).filter(GatherStep.Gather.class::isInstance)
            .map(GatherStep.Gather.class::cast).toList();
    }

    boolean smelts() {
        return steps.values().stream().flatMap(List::stream).anyMatch(GatherStep.Smelt.class::isInstance);
    }

    /** What is mined with each kind of tool, and how many. */
    private Map<String, Map<String, Integer>> work() {
        var result = new HashMap<String, Map<String, Integer>>();
        for (var step : mining()) {
            if (step.toolKind() != null) result.computeIfAbsent(step.toolKind(), ignored -> new HashMap<>())
                .merge(step.item(), step.itemCount(), Integer::sum);
        }
        return result;
    }

    /** The steps in the order they are done, each with what the replacement of worn tools asks of it. */
    List<GatherStep> ordered() {
        var held = new LinkedHashMap<String, List<GatherStep>>();
        steps.forEach((key, planned) -> held.put(key, holding(key, planned)));
        var ordered = Scheduler.order(held, dependencies, GatherStep::group);
        var placed = new HashSet<Recipe.Station>();
        List<GatherStep> result = new ArrayList<>();
        for (var step : ordered) {
            if (step instanceof GatherStep.Craft || step instanceof GatherStep.Smelt) {
                var station = Recipe.Station.valueOf(step.group().toUpperCase(java.util.Locale.ROOT));
                if (stations.contains(station) && placed.add(station)) result.add(new GatherStep.PlaceStation(step.group()));
            }
            result.add(step);
        }
        return result;
    }

    /** The steps planned under {@code key}, an item or the rest of one, with the hold on the last: the work itself. */
    private List<GatherStep> holding(String key, List<GatherStep> planned) {
        var step = planned.getLast();
        String tool = planned.getFirst() instanceof GatherStep.Equip gear ? gear.item() : null;
        var material = replacements.of(key.endsWith(Scheduler.REST) ? key.substring(0, key.length() - Scheduler.REST.length()) : key);
        // A tool it is planned with after all, no other getting the block, is not barred from it.
        var barred = step instanceof GatherStep.Gather
            ? material.barred().stream().filter(item -> !item.equals(tool)).sorted().toList() : List.<String>of();
        String awaits = tool != null && replacements.replaces(tool) && waits(key, tool, material) ? tool : null;
        var hold = new GatherStep.Hold(awaits, barred);
        if (hold.equals(GatherStep.Hold.NONE)) return planned;
        var result = new ArrayList<>(planned);
        result.set(result.size() - 1, step.with(hold));
        return result;
    }

    /**
     * Whether the step comes after the replacement of the tool it wears: after its craft, or after the material the
     * plan mines before it. Never for a step the craft or that material itself comes after.
     */
    private boolean waits(String key, String tool, Replacements.Material material) {
        if (dependencies.getOrDefault(key, Set.of()).contains(tool) && !Scheduler.needs(tool, dependencies).contains(key)) {
            return true;
        }
        return material.after().stream().anyMatch(earlier ->
            (steps.containsKey(earlier) || steps.containsKey(earlier + Scheduler.REST))
                && !Scheduler.needs(earlier, dependencies).contains(key));
    }

    private Map<String, Integer> requiredTools() {
        var result = new LinkedHashMap<String, Integer>();
        uses.forEach((item, count) -> {
            int copies = copies(model.toolPolicy.tool(item), count);
            if (copies > 0) result.put(item, copies);
        });
        return result;
    }

    /** The new copies {@code count} uses take; none of a held tool no more of which can be had, which does what it can. */
    private int copies(Tool tool, int count) {
        if (model.options.unreplaceable().contains(tool.item()) && model.inventory.count(tool.item()) > 0) return 0;
        return Math.max(0, Math.ceilDiv(count - ToolPolicy.heldUses(model.inventory, tool), tool.durability()));
    }

    private void use(Tool tool, int count, Set<String> deps) {
        uses.merge(tool.item(), count, Integer::sum);
        if (!targets.contains(tool.item())) have.put(tool.item(), 0);
        deps.add(tool.item());
    }

    /**
     * {@code held} is the stock of {@code item} the body already has toward this need. It goes into the proposed tool's
     * own material first, so a body holding cobble makes its stone pickaxe at once and needs no lesser tool to mine
     * the material for it.
     */
    private void mine(String item, int n, int held, Block block, Set<String> deps) {
        var material = replacements.of(item);
        if (!material.barred().isEmpty()) {
            // The share of the tools that cannot supply their replacement is another tool's; the work's own rest waits for it.
            int share = material.asked() ? Math.clamp(material.share() - held, 0, n) : n;
            Tool replaced = model.toolPolicy.tool(material.barred().iterator().next());
            split(item, n, share, block, replaced, material.barred(), deps);
            return;
        }
        Tool proposed = graph.proposedCeiling(block);
        int bootstrap = bootstrap(item, block, proposed);
        if (bootstrap > 0) bootstrap = Math.max(0, bootstrap - held);
        split(item, n, bootstrap < 0 ? n : bootstrap, block, proposed, Set.of(), deps);
    }

    /** Mines {@code first} of the {@code n} with a tool not {@code barred}, and the rest with {@code later} once it is made. */
    private void split(String item, int n, int first, Block block, Tool later, Set<String> barred, Set<String> deps) {
        if (first >= n) {
            minePart(item, n, block, barred, deps);
            return;
        }
        if (first > 0) minePart(item, first, block, barred, deps);
        int rest = n - first;
        int count = CostModel.units(rest, block.yield()) + block.margin();
        var restDeps = new HashSet<String>();
        use(later, count, restDeps);
        String key = item + Scheduler.REST;
        dependencies.put(key, restDeps);
        cost += count * CostModel.blockCost(block, later);
        steps.put(key, List.of(new GatherStep.Equip(later.item()), miningStep(item, rest, block, count, later)));
    }

    private int bootstrap(String item, Block block, Tool proposed) {
        if (proposed == null || model.inventory.has(proposed.item(), 1) || !graph.upstream(proposed).contains(item)) return -1;
        for (Recipe recipe : model.sources.recipes.getOrDefault(proposed.item(), List.of())) {
            if (recipe.cookTicks() != 0) continue;
            int material = recipe.inputs().stream().filter(in -> in.options().contains(item)).mapToInt(Recipe.Ingredient::count).sum();
            if (material > 0) return material * make.getOrDefault(proposed.item(), 0);
        }
        return -1;
    }

    private void minePart(String item, int n, Block block, Set<String> barred, Set<String> deps) {
        int count = CostModel.units(n, block.yield()) + block.margin();
        Tool bestTool = null;
        double bestCost = CostModel.INF;
        var choices = model.miningTools(block, model.held.cost(), graph.miningCeiling(block, item));
        var allowed = choices.stream().filter(tool -> tool == null || !barred.contains(tool.item())).toList();
        // With no other tool that gets this block, the barred one mines what it can.
        for (Tool tool : allowed.isEmpty() ? choices : allowed) {
            double price = count * CostModel.blockCost(block, tool);
            if (tool != null) {
                int before = uses.getOrDefault(tool.item(), 0);
                int added = copies(tool, before + count) - copies(tool, before);
                if (added > 0) price += added * CostModel.price(model.held.cost(), tool.item());
            }
            if (price < bestCost) {
                bestTool = tool;
                bestCost = price;
            }
        }
        if (!Double.isFinite(bestCost)) {
            missing.add(new Missing(item, model.reason(item)));
            return;
        }
        surplus(item, (int) (count * block.yield() + CostModel.EPS) - n);
        cost += count * CostModel.blockCost(block, bestTool);
        var step = miningStep(item, n, block, count, bestTool);
        if (bestTool == null) {
            steps.put(item, List.of(step));
        } else {
            use(bestTool, count, deps);
            var material = replacements.of(item);
            deps.removeAll(material.unwaited());
            deps.addAll(material.after());
            steps.put(item, List.of(new GatherStep.Equip(bestTool.item()), step));
        }
    }

    private GatherStep.Gather miningStep(String item, int n, Block block, int count, Tool tool) {
        var standIns = new ArrayList<List<String>>();
        if (!targets.contains(item) || flexible.contains(item)) {
            for (String alt : new TreeSet<>(alternatives.getOrDefault(item, Set.of()))) {
                if (alt.equals(item)) continue;
                for (Block option : model.sources.blocks.getOrDefault(alt, List.of())) {
                    if (java.util.Objects.equals(option.kind(), block.kind()) && option.rank() <= block.rank() && !option.required()) {
                        standIns.add(List.of(alt, option.block()));
                        break;
                    }
                }
            }
        }
        return new GatherStep.Gather(block.block(), count, tool == null ? null : block.kind(),
            model.pack.drops().tier(block.rank()), item, n, block.margin(), block.yield(), standIns);
    }

    private void animal(String item, int n, CostModel.Mob source, Set<String> deps) {
        var animal = source.animal();
        var loot = animal.loot();
        int margin = GatherSources.margin(loot);
        int count = CostModel.units(n, loot.expected()) + margin;
        surplus(item, (int) (count * loot.expected() + CostModel.EPS) - n);
        cost += count * model.animalCost(animal);
        if (source.tool() == null) {
            var hunt = new GatherStep.Hunt(animal.type(), count, item, n, model.weapon, loot.expected(), margin);
            steps.put(item, model.weapon == null ? List.of(hunt) : List.of(new GatherStep.Equip(model.weapon), hunt));
        } else {
            use(source.tool(), count, deps);
            steps.put(item, List.of(new GatherStep.Equip(source.tool().item()),
                new GatherStep.Shear(animal.type(), count, item, n, loot.expected(), margin)));
        }
    }

    private void transform(String item, int n, CostModel.Conversion source, Set<String> deps) {
        var transform = source.transform();
        Tool tool = graph.transformTool(source, item);
        int times = Math.ceilDiv(n, transform.count());
        int output = times * transform.count();
        surplus(item, output - n);
        addNeed(transform.input(), times, deps);
        use(tool, times, deps);
        cost += times * CostModel.TRANSFORM_TICKS;
        steps.put(item, List.of(new GatherStep.Equip(tool.item()), new GatherStep.Transform(
            transform.id(), times, transform.input(), item, tool.kind(), output)));
    }

    private void make(String item, int n, Making source, Set<String> deps) {
        var recipe = source.recipe();
        int times = Math.ceilDiv(n, recipe.count());
        int output = times * recipe.count();
        surplus(item, output - n);
        Map<String, Integer> used = new LinkedHashMap<>();
        for (int slot = 0; slot < recipe.inputs().size(); slot++) {
            var input = recipe.inputs().get(slot);
            String chosen = CostModel.pick(input, model.held.cost());
            alternatives.put(chosen, standIns(recipe, slot, input, chosen));
            int count = input.count() * times;
            addNeed(chosen, count, deps);
            used.merge(chosen, count, Integer::sum);
        }
        if (!model.hasStation(recipe.station())) {
            String station = recipe.station().block();
            if (stations.add(recipe.station())) {
                cost += CostModel.PLACE_TICKS;
                addNeed(station, 1, deps);
            } else {
                deps.add(station);
            }
        }
        String station = CostModel.stationName(recipe.station());
        if (source.fuel() == null) {
            cost += times * CostModel.CRAFT_TICKS;
            steps.put(item, List.of(GatherStep.Craft.of(recipe.id(), times, station, item, used, output)));
        } else {
            int ticks = times * recipe.cookTicks();
            var fuel = fuel(item, ticks, source.fuel());
            int count = Math.ceilDiv(ticks, fuel.ticks());
            addNeed(fuel.item(), count, deps);
            cost += times * (CostModel.CRAFT_TICKS + recipe.cookTicks() * 0.25);
            steps.put(item, List.of(new GatherStep.Smelt(recipe.id(), times, fuel.item(), count, station,
                item, used.keySet().iterator().next(), output)));
        }
    }

    private Set<String> standIns(Recipe recipe, int slot, Recipe.Ingredient input, String chosen) {
        var group = new HashSet<>(input.options());
        List<Integer> shape = recipe.inputs().stream().map(Recipe.Ingredient::count).toList();
        for (String alt : alternatives.getOrDefault(recipe.output(), Set.of())) {
            for (Recipe other : model.sources.recipes.getOrDefault(alt, List.of())) {
                if (other.station() == recipe.station() && other.count() == recipe.count()
                    && shape.equals(other.inputs().stream().map(Recipe.Ingredient::count).toList())) {
                    group.addAll(other.inputs().get(slot).options());
                }
            }
        }
        var earlier = alternatives.get(chosen);
        if (earlier != null && !earlier.isEmpty()) group.retainAll(earlier);
        return group;
    }

    private CostModel.Fuel fuel(String output, int ticks, CostModel.Fuel fallback) {
        var best = fallback;
        double price = CostModel.INF;
        for (var fuel : model.expansionFuels) {
            if (fuel.item().equals(output)) continue;
            int units = Math.ceilDiv(ticks, fuel.ticks());
            int held = Math.min(units, have.getOrDefault(fuel.item(), 0));
            double candidate = held * CostModel.HELD;
            if (held < units) candidate += (units - held) * CostModel.price(model.fresh.cost(), fuel.item());
            if (candidate < price) {
                price = candidate;
                best = fuel;
            }
        }
        return best;
    }

    private void addNeed(String item, int count, Set<String> deps) {
        need.merge(item, count, Integer::sum);
        deps.add(item);
    }

    private void surplus(String item, int count) {
        if (count > 0) surplus.merge(item, count, Integer::sum);
    }
}
